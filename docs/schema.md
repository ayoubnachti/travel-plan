# Data schemas

Travel-Plan uses two databases: PostgreSQL for the services' data and Neo4j for
phase 2 recommendations. How they run and how to connect: [ops/data-stores.md](ops/data-stores.md).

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
```

| Table | Why it looks like this |
|---|---|
| `users` | One row per account. `role` is text with a CHECK, not a PostgreSQL enum: JPA maps it with `@Enumerated(STRING)`, and adding a role later is one CHECK change. `username` is unique and must be lower case, so `Admin` and `admin` can't both exist. Only a BCrypt hash of the password is stored. `email` (unique, lower case) and `full_name` were added by V2 (TP-16): nullable first, existing rows filled (the seeded `admin` got `admin@travel-plan.local`), then `NOT NULL`, so V2 also runs on a database that already holds data. |
| `refresh_tokens` | Only a SHA-256 hash of each refresh token is stored: a copy of the database gives no usable token. Each refresh revokes the old row and adds a new one (rotation, ADR-013). |

| Delete | Effect |
|---|---|
| a user | its refresh tokens are deleted (`ON DELETE CASCADE`). Its bookings are deleted by the `user.deleted` event (ADR-005, TP-16 part 2). The API refuses to delete your own account or the last ADMIN (ADR-015, [users-api.md](users-api.md)). |

### `booking_db` (TP-18)

Migrations: `backend/booking/src/main/resources/db/migration`.

```mermaid
erDiagram
    travel_seats ||--o{ bookings : "has"
    travel_seats {
        uuid travel_id PK "id from the travel service"
        int booked "places taken, >= 0"
    }
    bookings {
        uuid id PK
        uuid travel_id FK
        uuid user_id "id from the user service"
        timestamptz created_at
    }
    processed_events {
        uuid event_id PK
        timestamptz processed_at
    }
```

| Table | Why it looks like this |
|---|---|
| `travel_seats` | One row per travel that has bookings. The travel's capacity is not copied here: booking reads it from the travel service on each booking. Adding a traveler locks this row (`SELECT … FOR UPDATE`, ADR-007), so two requests can't take the last place at the same time. |
| `bookings` | One row per traveler on a travel (ADR-002). `UNIQUE (travel_id, user_id)`: the same traveler can't be added twice. `travel_id` and `user_id` are ids from other services, so there is no foreign key to them (each service has its own database). Indexed on `user_id` for `user.deleted`. |
| `processed_events` | Event ids already handled. RabbitMQ can deliver a message twice; the consumer writes the id in the same transaction as its work, so the second delivery does nothing (ADR-005). |

| Delete | Effect |
|---|---|
| a travel (`travel.deleted` event) | its `travel_seats` row is deleted, and with it that travel's bookings (`ON DELETE CASCADE`). |
| a traveler from a travel (API) | the booking row is deleted, `booked` goes down by one. No history is kept (known limit). |

## Neo4j

### Why a graph, and why it is empty now

Phase 2 must recommend travels "based on previous participation and feedback, using at
least 3 travel fields". That is a graph question: *travelers who liked travels like
yours also went to...*. In phase 1 no feature needs it, so Neo4j runs with its schema
but holds no data (ADR-008). In phase 2, one recommendation service owns it and fills it
from events.

### Model

The 3 travel fields are **destination, activity and accommodation**. Each one is a
**shared node**: two travels to Marrakech point to the same `Destination` node. That
shared node is what links travelers who never booked the same travel.

```mermaid
flowchart LR
    U((User)) -- BOOKED --> T((Travel))
    U -- "RATED {score}" --> T
    T -- ORGANIZED_BY --> M((User<br/>manager))
    T -- GOES_TO --> D((Destination))
    T -- INCLUDES --> A((Activity))
    T -- STAYS_IN --> H((Accommodation))
```

| Node | Key | Other properties | Comes from |
|---|---|---|---|
| `User` | `id` (UUID from `user_db`) | `role` | `user` events |
| `Travel` | `id` (UUID from `travel_db`) | `startDate` | `travel` events |
| `Destination` | `key`: normalized name, lowercase | `name` | `travel` events |
| `Activity` | `key`: normalized type, lowercase | `name` | `travel` events |
| `Accommodation` | `key`: normalized type, lowercase | `name` | `travel` events |

| Relationship | Meaning | Comes from |
|---|---|---|
| `(User)-[:BOOKED]->(Travel)` | took part in the travel | `booking` events |
| `(User)-[:RATED {score}]->(Travel)` | gave feedback, score 1–5 | phase 2 feedback |
| `(Travel)-[:ORGANIZED_BY]->(User)` | the travel manager | `travel` events |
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
| `travel_start_date` | range index | fast "travels that have not started yet" filter |

Each uniqueness constraint also creates the index behind it. Community edition has
only uniqueness constraints: "required property" checks (existence and key constraints)
are Enterprise only, so the phase 2 service checks them.

Show them (Neo4j Browser in dev, SSH tunnel on the server):

```cypher
SHOW CONSTRAINTS;
SHOW INDEXES;
```

### Example recommendation (phase 2 sketch, not run in phase 1)

```cypher
// Travels that share a destination, activity or accommodation with travels the user
// booked or rated 4+, that the user has not booked, and that have not started yet.
MATCH (me:User {id: $userId})-[r:BOOKED|RATED]->(:Travel)-[:GOES_TO|INCLUDES|STAYS_IN]->(f)
WHERE type(r) = 'BOOKED' OR r.score >= 4
MATCH (f)<-[:GOES_TO|INCLUDES|STAYS_IN]-(t:Travel)
WHERE t.startDate > date()
  AND NOT EXISTS { (me)-[:BOOKED]->(t) }
RETURN t.id AS travelId, count(DISTINCT f) AS sharedFields
ORDER BY sharedFields DESC
LIMIT 10;
```

`travel_start_date` serves the date filter. The uniqueness constraints make the
`{id: $userId}` lookup and the event updates (`MERGE` by id or key) fast and free of duplicates.
