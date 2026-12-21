# Travels API

Travel offers and their details live in the `travel` service. The API is behind the gateway at
`https://travel.ayoubnachti.dev/api/travels` (dev: `http://127.0.0.1:8080/api/travels`).
Login and tokens: [auth.md](auth.md). Database: [schema.md](schema.md#travel_db-tp-20).
Saved and deleted events: [travel-events.md](travel-events.md). The API follows the L4 contract in
[contracts.md](contracts.md#3-travels).

Every endpoint requires `Authorization: Bearer <access token>`. Errors use
`application/problem+json`.

## Endpoints

| Method and path | Allowed roles | Request | Success | Errors |
|---|---|---|---|---|
| `GET /api/travels` | any | Optional `managerId` UUID | 200 list, including past travels | 400 invalid `managerId`; 403 a manager asks for another manager's list |
| `GET /api/travels/{id}` | any | UUID path parameter | 200 travel | 400 invalid id; 404 unknown travel |
| `GET /api/travels/upcoming?page=&size=` | any | `page` defaults to 0; `size` defaults to 20 and is capped at 100 | 200 page, soonest start date first | 400 invalid page or size |
| `POST /api/travels` | `TRAVEL_MANAGER`, `ADMIN` | Travel body | 201 travel | 400 invalid fields; 403 manager assignment mismatch; 404 manager not found; 409 assigned user is not a manager |
| `PUT /api/travels/{id}` | travel manager, `ADMIN` | Travel body plus `version` | 200 updated travel | 400 invalid fields; 403 manager does not own it; 404 unknown travel; 409 stale version or invalid manager role |
| `DELETE /api/travels/{id}` | travel manager, `ADMIN` | UUID path parameter | 204 | 403 manager does not own it; 404 unknown travel |
| `POST /api/travels/reassign` | `ADMIN` | `{"fromManagerId":"…","toManagerId":"…"}` | 200 `{"reassigned": n}` | 400 invalid or identical ids; 404 target manager not found; 409 target is not a manager |
| `POST /api/travels/republish` | `ADMIN` | Empty body | 202 `{"published": n}` | ProblemDetail on failure |

`TRAVEL_MANAGER` receives only their own travels from `GET /api/travels`, whether or not
`managerId` is supplied. Asking for a different manager's list returns 403. `ADMIN` may list all
travels or filter by manager. Other roles may browse all travels or filter the list.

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

Only travels starting today or later are included. Travel details are available to all roles. The
booking-conflict check for deletion belongs to L5 and is not implemented here.
