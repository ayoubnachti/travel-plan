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
