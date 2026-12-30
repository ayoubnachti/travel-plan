# Data schemas

Travel-Plan uses PostgreSQL for service data, Elasticsearch for search, and Neo4j for
recommendations. How they run and how to connect: [ops/data-stores.md](ops/data-stores.md).

## Explain it in the audit

1. **Why one database per service, not one shared database?** Each service owns its data, so it
   deploys and migrates on its own (ADR-002). All four databases share one PostgreSQL server to
   save memory. Each one has its own user, and `CONNECT` is removed from `PUBLIC`, so a service
   can't open another service's database (ADR-007).
2. **How do deletes cascade?** Inside one database, with foreign keys `ON DELETE CASCADE`: a
   travel's destinations, activities, accommodations and transports; a user's refresh tokens.
   Bookings no longer cascade (TP-103): `booking` keeps them for My trips and the statistics. A
   travel with an active booking can't be deleted (409); after a delete, `booking` cancels any
   active booking left and marks its travel copy deleted. After a user delete, `booking` cancels
   the user's upcoming bookings and removes the user id from all of them. Across services, with
   events: `user.deleted` and `travel.saved` and `travel.deleted` are written to an outbox table in
   the same transaction as the change, and `booking` handles the matching events (ADR-005).
3. **Why do `bookings.user_id` and `travels.manager_id` have no foreign key?** The user and the
   travel live in other databases. A foreign key can't cross databases. Events keep them in step
   instead (answer 2).
4. **What stops two admins from breaking the data at the same time?** `travels.version`
   (optimistic locking): an edit built on an old copy gets 409. Adding a traveler locks the
   travel's `travel_seats` row (`SELECT … FOR UPDATE`), so two requests can't take the last
   place. A partial unique index on `bookings (travel_id, user_id)` counts **active** bookings
   only (`PENDING`, `CONFIRMED`): the same traveler can't hold two places on one travel, but can
   subscribe again after cancelling (TP-103, V2).
5. **Why can't a payment method in use be deleted?** Anything that points to it uses
   `ON DELETE RESTRICT`, so payment history can't disappear with its method. The API answers 409
   (ADR-022). Since TP-105 that table is `payments`.
6. **Who changes the schema?** Flyway, with versioned SQL files in each service's
   `src/main/resources/db/migration`. Hibernate only checks the schema (`ddl-auto=validate`).
7. **Why Neo4j?** Recommendations follow paths in a graph: from a user to the trips they booked,
   to the destination, activity and accommodation nodes those trips share with other travels. One
   Cypher query computes the score from these paths, weighted by the user's ratings (Neo4j part
   below, and [recommendations.md](recommendations.md), "Explain it in the audit").
8. **How do you show it?** PostgreSQL: `\d` in `psql`, run inside the PostgreSQL container
   (`docker exec`). Neo4j: `SHOW CONSTRAINTS; SHOW INDEXES;` in the Neo4j Browser, on
   `127.0.0.1:7474` in dev, through an SSH tunnel on the server
   ([ops/data-stores.md](ops/data-stores.md), "Admin UIs on the server").

## PostgreSQL

One server, one database and one user per service (ADR-007).

| Service | Database | User | Schema owner |
|---|---|---|---|
| `user` | `user_db` | `user_svc` | Flyway in `backend/user` (TP-13) |
| `travel` | `travel_db` | `travel_svc` | Flyway in `backend/travel` (TP-20) |
| `booking` | `booking_db` | `booking_svc` | Flyway in `backend/booking` (TP-18) |
| `payment` | `payment_db` | `payment_svc` | Flyway in `backend/payment` (TP-21) |

Rules:

- Each user owns its database and can only open that one.
- Services never use the `postgres` superuser.
- Flyway changes the schema. Hibernate only checks it (`ddl-auto=validate`).
- A service never reads another service's database. It calls its API or reacts to its events (ADR-005).

The tables of each database are added here by the ticket that creates them.

### `payment_db` (TP-21)

Migrations: `backend/payment/src/main/resources/db/migration`.

```mermaid
erDiagram
    payment_methods ||--o{ payments : "pays with"

    payment_methods {
        uuid id PK
        varchar provider UK "STRIPE | PAYPAL | CARD"
        varchar display_name
        boolean available
        boolean enabled
        timestamptz created_at
        timestamptz updated_at
    }

    payments {
        uuid id PK
        uuid user_id
        uuid travel_id
        uuid payment_method_id FK
        varchar method "PAYPAL | CARD"
        numeric amount "> 0"
        varchar currency
        varchar status "CREATED | CAPTURED | REFUSED | REFUNDED | CLOSED"
        varchar paypal_order_id UK
        uuid booking_id UK "null until captured"
        varchar paypal_capture_id UK "null until captured"
        varchar paid_with "null | PAYPAL | CARD"
        timestamptz created_at
        timestamptz updated_at
    }
```

| Table | Why it looks like this |
|---|---|
| `payment_methods` | One admin-managed record per provider. V2 adds `CARD` to the provider CHECK and inserts `PAYPAL` and `CARD` (available, enabled) unless the provider already has a row. `available` is provider/system availability for the current region; Stripe is always unavailable in Morocco. `enabled` is the administrator's enable/disable setting. |
| `payments` | One row per PayPal order (TP-105, V2). It replaces the TP-21 stand-in table, dropped in V2. `user_id` and `travel_id` are ids from other services, so there is no foreign key to them. `payment_method_id` is a foreign key `ON DELETE RESTRICT`, indexed: a method that has payments can't be deleted (409). `amount` is `numeric(8,2)` and must be above 0; it comes from `travel`, never from the browser. `paypal_order_id` is unique. `booking_id` is set when a capture starts (and set back to null when PayPal says the order is not approved) or when a refund closes a payment that was never captured; `paypal_capture_id` and `paid_with` are set when PayPal captures (TP-105 step 2). `booking_id` and `paypal_capture_id` are unique, so one payment pays for one booking. `method`, `status` and `paid_with` are text with a CHECK, mapped with `@Enumerated(STRING)`. |


### `travel_db` (TP-20)

Migration: `backend/travel/src/main/resources/db/migration`.

```mermaid
erDiagram
    travels ||--o{ destinations : "has"
    travels ||--o{ activities : "includes"
    travels ||--o{ accommodations : "uses"
    travels ||--o{ transports : "uses"

    travels {
        uuid id PK
        text title
        text description
        date start_date
        date end_date
        integer duration_days "generated, inclusive"
        integer capacity
        numeric price "EUR, precision 8 scale 2"
        uuid manager_id
        bigint version "optimistic locking"
    }

    outbox_events {
        uuid id PK "= eventId"
        uuid aggregate_id "travel id, no FK"
        varchar event_type
        jsonb payload
        varchar traceparent
        timestamptz created_at
        timestamptz published_at "null = not sent"
        varchar claimed_by
        timestamptz locked_until
    }

    destinations {
        uuid id PK
        uuid travel_id FK
        text name
    }

    activities {
        uuid id PK
        uuid travel_id FK
        text type
        text name
    }

    accommodations {
        uuid id PK
        uuid travel_id FK
        text type
        text name
    }

    transports {
        uuid id PK
        uuid travel_id FK
        text type
        text name
    }
```

| Table | Why it looks like this |
|---|---|
| `travels` | One row per travel. `price` is EUR in `NUMERIC(8,2)`; the API limits it to 0–100000. `manager_id` identifies its manager from the user service; it is not a cross-database foreign key. `duration_days` is generated by PostgreSQL and counts both the start and end dates. `version` supports optimistic locking. |
| `destinations` | Destination entries belonging to a travel. The create and update API requests require at least one destination through Bean Validation; the database does not enforce this minimum. |
| `activities` | Optional activities belonging to a travel. `type` classifies each activity. |
| `accommodations` | Optional accommodation entries belonging to a travel. |
| `transports` | Optional transport entries belonging to a travel. |
| `outbox_events` (TP-17, V2 + V3) | Events waiting to be sent to RabbitMQ, written in the same transaction as the change (ADR-005). `aggregate_id` has no foreign key: the travel may already be gone when its `travel.deleted` row is read. `claimed_by` + `locked_until` let one replica claim a row at a time. Details: [travel-events.md](travel-events.md). |

Constraints and indexes:

- `travels_dates_check`: `end_date >= start_date`.
- `travels_capacity_check`: `capacity > 0`.
- `travels_price_check`: `price >= 0`.
- All four child tables reference `travels(id)` with `ON DELETE CASCADE`.
- Indexes on `travels.manager_id` and each child table's `travel_id`.
- `outbox_events_pending_idx` on `(locked_until, created_at, id)` for unsent rows only, used by the relay's claim.
- Flyway owns the schema; Hibernate validates it with `ddl-auto=validate`.
- Updates use optimistic locking through `version`; stale updates return HTTP 409.
- Travel capacity is exposed by the Travel API. Booking owns booking availability and concurrency.
- V4 adds `travels.price` with a zero default for existing phase-1 travels.


### `user_db` (TP-13, TP-16)

Migrations: `backend/user/src/main/resources/db/migration`.

```mermaid
erDiagram
    users ||--o{ refresh_tokens : "has"
    users {
        uuid id PK
        varchar username UK "lower case only"
        varchar email UK "lower case only (V2)"
        varchar full_name "V2"
        varchar password_hash "BCrypt"
        varchar role "ADMIN | TRAVEL_MANAGER | TRAVELER"
        timestamptz created_at
        timestamptz updated_at
        bigint version "optimistic locking"
    }
    refresh_tokens {
        uuid id PK
        uuid user_id FK
        varchar token_hash UK "SHA-256, hex"
        timestamptz expires_at
        timestamptz revoked_at "null = not revoked"
        timestamptz created_at
    }
    outbox_events {
        uuid id PK "= eventId"
        uuid aggregate_id "user id, no FK"
        varchar event_type
        jsonb payload
        varchar traceparent
        timestamptz created_at
        timestamptz published_at "null = not sent"
        varchar claimed_by
        timestamptz locked_until
    }
```

| Table | Why it looks like this |
|---|---|
| `users` | One row per account. `role` is text with a CHECK, not a PostgreSQL enum: JPA maps it with `@Enumerated(STRING)`, and adding a role later is one CHECK change. `username` is unique and must be lower case, so `Admin` and `admin` can't both exist. Only a BCrypt hash of the password is stored. `email` (unique, lower case) and `full_name` were added by V2 (TP-16): nullable first, existing rows filled (the seeded `admin` got `admin@travel-plan.local`), then `NOT NULL`, so V2 also runs on a database that already holds data. |
| `refresh_tokens` | Only a SHA-256 hash of each refresh token is stored: a copy of the database gives no usable token. Each refresh revokes the old row and adds a new one (rotation, ADR-013). |
| `outbox_events` (TP-16, V3) | Same table as travel's outbox (travel's V2 + V3 in one migration): the `user.deleted` row is written in the same transaction as the delete (ADR-005). `aggregate_id` has no foreign key: the user is gone when the row is sent. Details: [user-events.md](user-events.md). |

| Delete | Effect |
|---|---|
| a user | its refresh tokens are deleted (`ON DELETE CASCADE`). The `user.deleted` event makes booking cancel the user's upcoming bookings, free those places and keep all the user's bookings with `user_id` null (ADR-005, TP-103, [user-events.md](user-events.md)). The API refuses to delete your own account or the last ADMIN (ADR-015, [users-api.md](users-api.md)). |

### `booking_db` (TP-18, TP-103, TP-107)

Migrations: `backend/booking/src/main/resources/db/migration`. V1 is phase 1 (TP-18). V2 (TP-103,
Let's Travel L5) adds the booking status, the paid fields and the travel copy, on top of existing
data: phase 1 bookings become `CONFIRMED` with 0 paid. V4 (TP-105, L7) adds `amount_due`.

```mermaid
erDiagram
    travel_seats ||--o{ bookings : "has"
    travel_seats {
        uuid travel_id PK "id from the travel service"
        int booked "places taken, >= 0"
    }
    bookings {
        uuid id PK
        uuid travel_id FK "no cascade"
        uuid user_id "id from the user service, null = deleted user"
        timestamptz created_at
        varchar status "PENDING, CONFIRMED, CANCELLED"
        numeric amount_paid "8,2, >= 0, default 0"
        varchar paid_with "PAYPAL, CARD or null"
        uuid payment_id UK "null = no payment"
        timestamptz cancelled_at "set only when CANCELLED"
        numeric amount_due "8,2, null = no payment (V4)"
    }
    travel_copies {
        uuid travel_id PK "id from the travel service, no FK"
        bigint version
        text title
        date start_date
        date end_date
        numeric price "8,2"
        int capacity
        uuid manager_id
        timestamptz deleted_at "null = not deleted"
    }
    processed_events {
        uuid event_id PK
        timestamptz processed_at
    }
    outbox_events {
        uuid id PK "= eventId"
        uuid aggregate_id "booking or feedback id, no FK"
        varchar event_type "booking.confirmed, booking.cancelled, feedback.saved"
        jsonb payload
        varchar traceparent
        timestamptz created_at
        timestamptz published_at "null = not sent"
        varchar claimed_by
        timestamptz locked_until
    }
```

| Table | Why it looks like this |
|---|---|
| `travel_seats` | One row per travel that has (or had) bookings, or was deleted. Never deleted: a deleted travel keeps its row with `booked` 0 (TP-103). Booking reads the travel's capacity from the travel service on each booking, not from a copy. Adding a traveler locks this row (`SELECT … FOR UPDATE`, ADR-007), so two requests can't take the last place at the same time. |
| `bookings` | One row per traveler on a travel (ADR-002). `travel_id` and `user_id` are ids from other services, so there is no foreign key to them (each service has its own database). Indexed on `user_id` for `user.deleted`. Since V2 a booking has a `status` and the payment's result (`amount_paid`, `paid_with`, `payment_id`). Since V4 it also has `amount_due`: the travel's price when the place was taken, sent with every capture of a paid booking, so a retry sends the same amount even if the price changed. `amount_paid` can't hold it (0 while `PENDING`). Nullable, internal: never in an API answer. A row is kept (TP-103) after a cancel (`cancelled_at`), after its travel is deleted (`CANCELLED`) and after its user is deleted (`user_id` null). The only delete (TP-105): a `PENDING` booking whose payment was refused or is not possible. `status` and `paid_with` are text with a CHECK, mapped with `@Enumerated(STRING)`, like `users.role`. |
| `travel_copies` (V2) | A small copy of each travel: title, dates, price, capacity, manager and version. Saved when someone subscribes (`TravelCopyWriter`, in the booking's transaction), and from `travel.saved` once its reader exists (after #114). `travel.deleted` sets `deleted_at` and keeps the details (or inserts a row with only the id and `deleted_at`). Same or higher version replaces the copy, lower is ignored, a deleted copy is never touched. For reads only (My trips, statistics): the booking rules still read start date, capacity and manager from the travel service over HTTP. No foreign key from `bookings`: the copy can arrive after the booking. `deleted_at` remembers a deleted travel ("deleted wins", contracts section 7): subscribing checks it under the seats lock and answers 404. `user.deleted` reads `start_date` to know if a travel is upcoming. My trips (`GET /api/bookings/me`) reads it in one query with the bookings, without calling `travel`. |
| `processed_events` | Event ids already handled. RabbitMQ can deliver a message twice; the consumer writes the id in the same transaction as its work, so the second delivery does nothing (ADR-005). |
| `outbox_events` (V5, TP-107) | Booking confirmations, cancellations, and feedback are recorded with their business writes. The relay uses the travel/user lease and publisher-confirm pattern. Published rows stay for ADMIN republish, which creates fresh event ids. |

Constraints on `bookings` (V2):

| Constraint | Rule |
|---|---|
| `bookings_active_travel_user_key` | Partial unique index on `(travel_id, user_id) WHERE status IN ('PENDING', 'CONFIRMED')`: a user has at most one **active** booking per travel, and can subscribe again after cancelling. Replaces V1's `UNIQUE (travel_id, user_id)`. Null user ids never clash. |
| `bookings_status_check` | `status` is `PENDING`, `CONFIRMED` or `CANCELLED`. Default `CONFIRMED`, so a phase 1 replica still running during a deploy can insert. |
| `bookings_amount_paid_check` | `amount_paid >= 0`. Default 0. |
| `bookings_paid_with_check` | `paid_with` is `PAYPAL`, `CARD` or null. |
| `bookings_cancelled_at_check` | `cancelled_at` is set exactly when `status` is `CANCELLED`. |
| `bookings_payment_id_key` | One payment pays for one booking, cancelled ones included. |
| `bookings_travel_id_fkey` | `travel_id` references `travel_seats`, **without** `ON DELETE CASCADE` since V2: deleting a seats row that still has bookings fails. The code never deletes one (TP-103). |
| `travel_copies_complete_check` | A copy has all its details (version, title, dates, price, capacity, manager), unless `deleted_at` is set: `travel.deleted` can arrive before any `travel.saved`. |

| Delete | Effect |
|---|---|
| a travel (`travel.deleted` event) | nothing is deleted (TP-103). In one transaction, the consumer creates the `travel_seats` row if missing and locks it, cancels the travel's active bookings (`CANCELLED`, `cancelled_at`), sets `booked` to 0, and sets `deleted_at` on the travel copy (details kept, first date kept). |
| a traveler from a travel (API, `DELETE /api/bookings/{id}`) | a cancel, not a delete (TP-103): the row stays as `CANCELLED` with `cancelled_at`, `booked` goes down by one, once. A paid booking is refunded first (TP-105); `amount_paid` and `paid_with` stay. The traveler can subscribe again (a new row). |
| a `PENDING` booking whose payment was refused or is not possible (TP-105) | the row is deleted, only if still `PENDING`, under the seats lock; `booked` goes down by one only if a row was deleted. |
| a user (`user.deleted` event) | nothing is deleted (TP-103). Under each travel's seats lock, the user's active booking is cancelled and its place freed if the travel starts today or later, or has no copy; a travel that already started keeps the booking `CONFIRMED`. Then all the user's bookings, cancelled ones included, get `user_id` null. |

### Feedback and reports (booking, V3)

`feedback` keeps one 1–5 rating per traveler and travel, with an optional comment of up to 2000
characters. `reports` keeps one report per reporter and target, with a required reason of up to 2000
characters. Both tables retain their audit rows after account deletion: `feedback.user_id` and
`reports.reporter_id` are set to null by the `user.deleted` listener. The unique constraints allow
new users to rate or report after the original account has been removed.

## Neo4j

### Why a graph

Neo4j serves recommendations based on previous bookings and feedback, using destination,
activity and accommodation. Catalog owns the graph projection and receives events through
independent RabbitMQ queues; Neo4j retries do not hold Elasticsearch search messages.

### Model

The 3 travel fields are **destination, activity and accommodation**. Each one is a
**shared node**: two travels to Marrakech point to the same `Destination` node. That
shared node is what links travelers who never booked the same travel.

```mermaid
flowchart LR
    U((User)) -- "BOOKED {bookingId}" --> T((Travel))
    U -- "RATED {score, feedbackId}" --> T
    T -- GOES_TO --> D((Destination))
    T -- INCLUDES --> A((Activity))
    T -- STAYS_IN --> H((Accommodation))
```

| Node | Key | Other properties | Comes from |
|---|---|---|---|
| `User` | `id` (UUID from `user_db`) | — | booking and feedback events |
| `Travel` | `id` (UUID from `travel_db`) | `version` (-1 until `travel.saved` fills it), `deleted`, and the card fields: `title`, `description`, dates, `durationDays`, `capacity`, `price`, `managerId` (a plain property), `destinationNames`, `activityNames`, `accommodationNames`, `transports` | `travel.saved` |
| `Destination` | `key`: normalized name, lowercase | `name` | `travel` events |
| `Activity` | `key`: normalized type and name, lowercase | `type`, `name` | `travel` events |
| `Accommodation` | `key`: normalized type and name, lowercase | `type`, `name` | `travel` events |
| `Booking` | `id` (booking id) | `status`, `travelId`; no user id. A cancelled one stays, so a late confirmation can't bring it back | booking events |
| `DeletedUser` | `id` | deletion marker | `user.deleted` |
| `ProcessedEvent` | `id` (event id) | completion marker | graph event transaction |

| Relationship | Meaning | Comes from |
|---|---|---|
| `(User)-[:BOOKED {bookingId}]->(Travel)` | currently confirmed booking | `booking.confirmed`; removed on cancellation |
| `(User)-[:RATED {score, feedbackId}]->(Travel)` | feedback score, 1–5 | `feedback.saved` |
| `(Travel)-[:GOES_TO]->(Destination)` | one per destination | `travel` events |
| `(Travel)-[:INCLUDES]->(Activity)` | one per activity | `travel` events |
| `(Travel)-[:STAYS_IN]->(Accommodation)` | one per accommodation type | `travel` events |

### Constraints and indexes

File: `neo4j/constraints.cypher`. It runs on every deploy. Every statement uses
`IF NOT EXISTS`, so a re-run changes nothing.

| Name | Type | What it guarantees |
|---|---|---|
| `user_id` | uniqueness | one `User` node per user id |
| `travel_id` | uniqueness | one `Travel` node per travel id |
| `destination_key` | uniqueness | one `Destination` node per destination |
| `activity_key` | uniqueness | one `Activity` node per activity |
| `accommodation_key` | uniqueness | one `Accommodation` node per accommodation type |
| `processed_event_id` | uniqueness | graph applies an `eventId` once |
| `booking_id` | uniqueness | one booking state/tombstone node per booking |
| `deleted_user_id` | uniqueness | deleted users stay deleted after delayed booking events |
| `travel_start_date` | range index | fast "travels that have not started yet" filter |

Each uniqueness constraint also creates the index behind it. Community edition has
only uniqueness constraints: "required property" checks (existence and key constraints)
are Enterprise only, so the phase 2 service checks them.

Show them (Neo4j Browser in dev, SSH tunnel on the server):

```cypher
SHOW CONSTRAINTS;
SHOW INDEXES;
```

### Recommendation query

The query that runs (`GraphIndex.RECOMMENDATIONS_QUERY` in `backend/catalog`):

```cypher
MATCH (candidate:Travel)
WHERE candidate.version >= 0 AND candidate.deleted = false
  AND candidate.startDate >= date($today)
  AND NOT EXISTS { MATCH (:User {id: $userId})-[:BOOKED]->(candidate) }
CALL (candidate) {
  MATCH (me:User {id: $userId})-[:BOOKED]->(past:Travel)
  WITH DISTINCT me, past
  OPTIONAL MATCH (me)-[rating:RATED]->(past)
  WITH past, coalesce(rating.score, 3) / 5.0 AS weight
  MATCH (past)-[:GOES_TO|INCLUDES|STAYS_IN]->(shared)<-[:GOES_TO|INCLUDES|STAYS_IN]-(candidate)
  WITH shared, sum(weight) AS points
  ORDER BY CASE WHEN shared:Destination THEN 0 WHEN shared:Activity THEN 1 ELSE 2 END,
           shared.key
  RETURN sum(points) AS score,
         collect(CASE WHEN shared:Destination THEN 'Destination: ' + shared.name
                      WHEN shared:Activity THEN 'Activity: ' + shared.type + ': ' + shared.name
                      ELSE 'Accommodation: ' + shared.type + ': ' + shared.name END) AS reasons
}
OPTIONAL MATCH (:User)-[given:RATED]->(candidate)
WITH candidate, score, reasons,
     coalesce(avg(given.score), 0.0) AS averageRating, count(given) AS ratingCount
RETURN candidate, reasons
ORDER BY score DESC, averageRating DESC, ratingCount DESC, candidate.startDate ASC, candidate.id ASC
LIMIT 10
```

- Each shared node adds the booked trip's rating / 5, or 3 / 5 without a rating. The points add up
  over all booked trips; a trip booked twice counts once (`DISTINCT past`).
- Travels that are deleted, started, already booked or not filled yet (`version < 0`) are skipped.
- The shared nodes become the reasons: `Destination: Merzouga`, `Activity: Hiking: Dune walk`.
- Order: score, average rating, number of ratings, start date, id. At most 10. Travels with no
  shared node score 0 and fill the list by rating, with empty reasons. That is the whole list for a
  user without history.
- `travel_start_date` serves the date filter. The uniqueness constraints make the `{id: ...}`
  lookups and the `MERGE` of each event fast and free of duplicates.

How events keep the graph right (order, duplicates, deletes) and how to recover after an outage:
[recommendations.md](recommendations.md).

### Known risks

- **Neo4j is a projection.** Events are at-least-once and can arrive late or out of order; version
  checks, tombstones, and `eventId` deduplication protect the graph projection. PostgreSQL remains
  authoritative and retained outbox events can be republished.
- **It uses memory for no phase 1 feature.** Measured in dev, idle: 610–660 MiB with a 1 GiB
  limit ([ops/data-stores.md](ops/data-stores.md), "Memory").
- **Community edition limits.** One instance, no cluster. No roles: anyone who logs in can do
  everything, so Neo4j is protected by the internal `data` network and one password from Vault.
  Only uniqueness constraints: "required property" checks must be done by the phase 2 service.
- **The graph has one server.** Neo4j Community Edition does not cluster; RabbitMQ retains graph
  events for retry/dead-letter handling while Neo4j is unavailable.
