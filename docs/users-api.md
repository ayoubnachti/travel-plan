# Users API

Admin CRUD on accounts for the dashboard (TP-16). Lives in the `user` service, behind the
gateway at `https://travel.ayoubnachti.dev/api/users` (dev: `http://127.0.0.1:8080/api/users`).
Login and tokens: [auth.md](auth.md). Rules for deletes: ADR-015. Error format: ADR-020.

## Explain it in the audit

1. Every route needs an `ADMIN` access token, except the two below: no token is 401, another role is
   403 (the role is checked in `user`). `GET /api/users/me` and `GET /api/users/names` are open to
   the three roles (TP-99), and neither gives an email.
2. Bad input is a 400 ProblemDetail, never a 500: Bean Validation on the body, typed path and query
   parameters, and one shared error handler (`web/ApiExceptionHandler`).
3. Username and email are unique and stored in lower case. The service checks duplicates first
   for a clear 409; the database's unique constraints still catch two replicas creating the same
   account at the same moment (also a 409).
4. The admin can't delete their own account, and the last `ADMIN` can't be deleted or demoted
   (409, ADR-015). The check locks every ADMIN row, so two requests on the two replicas can't each
   remove "one of the two" last admins.
5. Deleting a user deletes their refresh tokens in the same transaction (`ON DELETE CASCADE`).
6. A `TRAVEL_MANAGER` who still has travels can't be deleted or moved to another role (409,
   ADR-015): `user` asks `travel` for their travels first. The admin moves them with one call,
   `POST /api/travels/reassign`, then deletes. The other way round, `travel` asks `user` that a
   travel's manager really is a `TRAVEL_MANAGER`. If the other service is down, the answer is 503
   and nothing changes.
7. **Deleting a user deletes their bookings** (TP-16 part 2b): the delete writes a `user.deleted`
   event in `user`'s outbox in the same transaction; booking deletes the user's bookings and frees
   their places shortly after ([user-events.md](user-events.md)). A refused delete sends nothing.

## Endpoints

All need `Authorization: Bearer <access token>`, of an `ADMIN` unless the table says otherwise. Every error body is
`application/problem+json`.

| Method and path | Request | Success | Errors |
|---|---|---|---|
| `POST /api/users` | `{"username","email","fullName","password","role"}` | 201, `Location: /api/users/{id}`, user | 400 invalid field or password over 72 bytes, 409 username or email taken |
| `GET /api/users?role=&page=&size=` | `role` optional; `page` ≥ 0 (default 0); `size` 1–100 (default 20) | 200 page, sorted by username | 400 unknown role or bad page/size |
| `GET /api/users/names?ids=` (any role) | 1 to 50 ids, comma-separated | 200 `[{"id","fullName","role"}]`, no fixed order; an unknown or deleted id is left out | 400 no id, more than 50, or not a UUID |
| `GET /api/users/{id}` | | 200 user | 400 id not a UUID, 404 |
| `PUT /api/users/{id}` | `{"email","fullName","role","password"?}` | 200 user | 400, 404, 409 email taken / last ADMIN demoted / TRAVEL_MANAGER with travels moved to another role / edited by another request at the same time, 503 `travel` down |
| `DELETE /api/users/{id}` | | 204 | 400, 404, 409 own account / last ADMIN / TRAVEL_MANAGER with travels, 503 `travel` down |
| `DELETE /api/users/me` (any role, TP-110) | no body: the id is the token's subject | 204, refresh cookie cleared | 401, 404 already deleted, 409 last ADMIN / TRAVEL_MANAGER with travels, 503 `travel` down |

`names`, `me` and `ping` ([auth.md](auth.md)) are literal paths and are not taken as an id.

Public sign-up is `POST /api/auth/register` ([auth.md](auth.md#endpoints)). It uses the same field rules
and the same duplicate checks as `POST /api/users`, and always creates a `TRAVELER`.

### Fields

| Field | Rule |
|---|---|
| `username` | 3–50 letters, digits, `.`, `_`, `-`; stored in lower case; **can't change** after create (a `username` in a PUT body is ignored) |
| `email` | valid address, at most 254 characters; stored in lower case; unique |
| `fullName` | not blank, at most 100 characters |
| `password` | 12–72 characters **and** at most 72 bytes in UTF-8 (BCrypt reads only 72 bytes); never returned. In a PUT: optional, `null` or absent keeps the current one |
| `role` | `ADMIN`, `TRAVEL_MANAGER` or `TRAVELER` |

A user in a response: `{"id","username","email","fullName","role","createdAt","updatedAt"}`.
A page: `{"content":[users],"page","size","totalElements","totalPages"}`.

### What a change does to sessions

- **New password:** every refresh token of that user is revoked; they log in again when their
  access token expires (at most 15 minutes).
- **New role:** takes effect at the user's next refresh, which reads the role from the database.
  The current access token keeps the old role until it expires (at most 15 minutes).
- **Delete:** refresh tokens are deleted with the row; an access token already issued stays valid
  until it expires (at most 15 minutes).

### Deleting my own account (TP-110)

`DELETE /api/users/me` runs the admin's delete path (`UserService.deleteOwnAccount`): the same
last-ADMIN lock and manager check, then the `user.deleted` outbox row and the delete in one
transaction, so booking and catalog do their part as for an admin's delete
([user-events.md](user-events.md)). The role is read from the database, not from the token. A
manager who still has travels gets 409 "You still manage N travel(s)...": they delete them, or ask
the admin to reassign them. The web app's button is on My profile; what it means for the user is on
the public `/privacy` page. Tests: `UserServiceTest` (`deletingMyOwnAccount*`),
`OwnAccountControllerTest`, `UserPersistenceIntegrationTest.deletingMyOwnAccountDeletesTheRowAndWritesUserDeleted`.

## Deleting or demoting a TRAVEL_MANAGER (ADR-015)

A manager who still manages travels keeps them until the admin moves them:

1. `DELETE /api/users/{id}`, or a `PUT` with another `role`, answers 409: "This TRAVEL_MANAGER
   can't be deleted: they manage 2 travel(s). Reassign them first with POST /api/travels/reassign."
2. The admin moves every travel to another manager in one call (in the `travel` service):

   | Method and path | Request | Success | Errors |
   |---|---|---|---|
   | `POST /api/travels/reassign` | `{"fromManagerId","toManagerId"}` | 200 `{"reassigned": n}` (0 is fine) | 400 missing id or the same id twice, 404 unknown `toManagerId`, 409 `toManagerId` is not a TRAVEL_MANAGER, 503 `user` down |

   One `UPDATE` moves them all and raises each travel's `version`, so a travel edit built on an
   older copy gets 409 instead of putting the old manager back. `fromManagerId` isn't checked: it
   may be a user who's already gone.
3. The delete (or the role change) now works.

How it's checked:

- `user` → `travel`: `GET /api/travels?managerId=` with the caller's token, before deleting or
  demoting a `TRAVEL_MANAGER` (`UserService.requireNoTravels`). Editing a manager who stays a
  manager, or deleting anyone else, doesn't call `travel`.
- `travel` → `user`: `GET /api/users/{id}` with the caller's token, on travel create, on travel
  update when `managerId` changes, and on reassign for `toManagerId`. Unknown user → 404, any other
  role → 409.
- Both use the same client style as `booking` (Spring HTTP Service Client on a load-balanced
  `RestClient`, 1 s connect / 2 s read timeouts, `client/RemoteClientsConfig`). No answer → 503
  ProblemDetail, nothing saved.

## Proof (dev stack, 2026-12-13)

Before TP-99, when every API was ADMIN only. The ping routes still are.

Logged in as the seeded ADMIN, then as the new TRAVELER:

```
$ curl -s -i ... -X POST /api/users -d '{"username":"traveler1",...,"role":"TRAVELER"}'
HTTP/1.1 201 Created
Location: /api/users/05d7781b-a9f0-4cda-94bf-852397e4f29c
$ curl ... -X POST /api/users -d '{"username":"traveler1",...}'          # same username
duplicate: 409
$ curl -s ... '/api/users?role=TRAVELER'
{"content":[{"id":"05d7781b-...","username":"traveler1","email":"t1@example.com","fullName":"Traveler One","role":"TRAVELER",...}],"page":0,"size":20,"totalElements":1,"totalPages":1}
$ curl -s ... -X DELETE /api/users/<own id>
{"detail":"You can't delete your own account.","status":409,"title":"Conflict"}
$ for p in users travels/ping bookings/ping payment-methods/ping; do ...; done   # traveler1's token
users: 403
travels/ping: 403
bookings/ping: 403
payment-methods/ping: 403
```

The last block is the live 403 for TP-15: a real `TRAVELER` token from `user` is refused by all four
services. Tests: `UserControllerTest` (every status, 401 and 403) and `UserServiceTest` (the 409 rules).

## Proof: managers (dev stack, 2026-12-15)

Two new `TRAVEL_MANAGER`s M1 and M2, one travel for M1, admin token:

```
POST /api/travels with the admin's id as managerId     → 409 (not a TRAVEL_MANAGER)
POST /api/travels with M1                               → 201
POST /api/travels/reassign {M1 → M1}                    → 400
POST /api/travels/reassign {M2 → admin}                 → 409
DELETE /api/users/M1                                    → 409 "This TRAVEL_MANAGER can't be deleted: they manage 1 travel(s). Reassign them first with POST /api/travels/reassign."
PUT /api/users/M1 role TRAVELER                         → 409
POST /api/travels/reassign {M1 → M2}                    → 200 {"reassigned":1}
DELETE /api/users/M1                                    → 204
both travel replicas stopped, DELETE /api/users/M2      → 503, and GET /api/users/M2 → 200 (nothing deleted)
```

Tests: `UserServiceTest` (delete / demote with and without travels, travel down, no call when not
needed), `TravelServiceTest` and `TravelControllerTest` (manager check, reassign), `RemoteClientsTest`
in both services (fake remote service: fields, token, errors).

## Known limits

- **A user's bookings disappear shortly after the delete, not with it** (about 1 s, the outbox
  relay; longer while RabbitMQ is down). Limits of the event: [user-events.md](user-events.md#known-limits).
- **A travel created for a manager at the very moment that manager is deleted keeps a deleted
  manager.** `user` counts the travels, then deletes: a create in between isn't seen. It needs two
  admins acting at once, and phase 1 has one; it isn't locked across the two services.
- **Each check needs the other service up.** Deleting or demoting a manager needs `travel`;
  creating a travel, changing its manager or reassigning needs `user`. Otherwise 503, nothing
  changes. Editing a travel without changing its manager works while `user` is down.
- **A deleted or demoted user's access token works until it expires** (at most 15 minutes):
  services check tokens without calling `user` (ADR-013).
- **A duplicate caught by the database** (the two-replica race) answers a generic "username or
  email already used" instead of naming the field.
