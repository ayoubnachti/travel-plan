# Travels API

Travel offers and their details live in the `travel` service. The API is behind the gateway at
`https://travel.ayoubnachti.dev/api/travels` (dev: `http://127.0.0.1:8080/api/travels`).
Login and tokens: [auth.md](auth.md). Database: [schema.md](schema.md#travel_db-tp-20).
Saved and deleted events: [travel-events.md](travel-events.md). The API follows the L4 contract in
[contracts.md](contracts.md#3-travels-travel).

Every endpoint requires `Authorization: Bearer <access token>`. Errors use
`application/problem+json`.

## Endpoints

| Method and path | Allowed roles | Request | Success | Errors |
|---|---|---|---|---|
| `GET /api/travels` | any | Optional `managerId` UUID | 200 list, including past travels | 400 invalid `managerId` |
| `GET /api/travels/{id}` | any | UUID path parameter | 200 travel | 400 invalid id; 404 unknown travel |
| `GET /api/travels/upcoming?page=&size=` | any | `page` defaults to 0; `size` defaults to 20 and is capped at 100 | 200 page, soonest start date first | 400 invalid page or size |
| `POST /api/travels` | `TRAVEL_MANAGER`, `ADMIN` | Travel body | 201 travel | 400 invalid fields; 403 manager assignment mismatch; 404 manager not found; 409 assigned user is not a manager |
| `PUT /api/travels/{id}` | travel manager, `ADMIN` | Travel body plus `version` | 200 updated travel | 400 invalid fields; 403 manager does not own it; 404 unknown travel; 409 stale version or invalid manager role |
| `DELETE /api/travels/{id}` | travel manager, `ADMIN` | UUID path parameter | 204 | 403 manager does not own it; 404 unknown travel; 409 the travel has an active booking; 503 `booking` did not answer, nothing deleted |
| `POST /api/travels/reassign` | `ADMIN` | `{"fromManagerId":"…","toManagerId":"…"}` | 200 `{"reassigned": n}` | 400 invalid or identical ids; 404 target manager not found; 409 target is not a manager |
| `POST /api/travels/republish` | `ADMIN` | Empty body | 202 `{"published": n}` | ProblemDetail on failure |

Any authenticated role may list all travels. The optional `managerId` parameter filters
the results by manager, regardless of the caller's role. Travel managers may browse
other managers' travels, but can only update or delete their own travels.

The create and update body contains `title`, `description`, `startDate`, `endDate`, `capacity`,
`price`, `managerId`, `destinations`, `activities`, `accommodations`, and `transports`. `price` is
required, EUR, from 0 to 100000 with at most two decimal places; 0 means free. A travel needs at
least one destination. `version` is required on update and increases for every saved change,
including edits to child lists.

A manager may omit `managerId`; the authenticated user's ID is used, and a manager cannot transfer
or edit another manager's travel. An admin must provide the ID of an existing `TRAVEL_MANAGER`.
Authorization always uses the signed token, not a manager ID supplied by the browser.

The upcoming endpoint returns:

```json
{
  "content": [],
  "page": 0,
  "size": 20,
  "totalElements": 0,
  "totalPages": 0
}
```

Only travels starting today or later are included. Travel details are available to all roles.

## Deleting a travel (TP-103)

`TravelService.delete` checks in this order, and writes nothing before booking's answer:

1. 404 unknown travel, then 403 not your travel. Neither calls `booking`.
2. Ask `booking`: `GET /internal/bookings/active?travelId=` (`BookingApi`), through Eureka with the
   caller's token, 1 s to connect and 2 s to read, like the `user` client. URL property
   `travelplan.clients.booking-url`, default `http://booking`.
3. **409** "This travel has active bookings. Remove them before deleting it." when `active` is above
   0. A `PENDING` booking counts, because money may have moved (contracts section 3).
4. **503** when the answer is unknown: no answer, a timeout, an error status, a 404 (booking answers
   0 for an unknown travel, so a 404 means the route is missing), an empty body, or a body without
   `active`. `active` is read as a boxed number, so a missing value is never taken for 0. Nothing is
   deleted.
5. Only with a known 0: the `travel.deleted` outbox row, then the delete, in one transaction.

- **Known race, accepted:** someone can subscribe between booking's answer and the delete. Booking's
  `travel.deleted` reader then cancels that booking and frees the place
  ([booking-api.md](booking-api.md#the-traveldeleted-consumer)), so no active booking stays on a
  deleted travel.
- **A database connection is held during the call:** `TravelService` is `@Transactional` on the
  whole class, so `delete` keeps its connection while it waits for booking (at most about 3 s). No
  row is locked or written before the answer.

Proof: `TravelServiceTest` (order of the checks, 409, 503 for no answer, a 404, an empty body and a
missing `active`, no call to `booking` for 404 and 403), `TravelPersistenceIntegrationTest` (after
409 and 503 the travel and its children are still there and no outbox row exists) and
`RemoteClientsTest` (URL, parameter, token, timeout, empty body and missing `active`).
