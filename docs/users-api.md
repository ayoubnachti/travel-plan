# Users API

Admin CRUD on accounts for the dashboard (TP-16 part 1). Lives in the `user` service, behind the
gateway at `https://travel.ayoubnachti.dev/api/users` (dev: `http://127.0.0.1:8080/api/users`).
Login and tokens: [auth.md](auth.md). Rules for deletes: ADR-015. Error format: ADR-020.

## Explain it in the audit

1. Every route needs an `ADMIN` access token, like every API in phase 1: no token is 401, another
   role is 403 (checked at the gateway and again in `user`).
2. Bad input is a 400 ProblemDetail, never a 500: Bean Validation on the body, typed path and query
   parameters, and one shared error handler (`web/ApiExceptionHandler`).
3. Username and email are unique and stored in lower case. The service checks duplicates first
   for a clear 409; the database's unique constraints still catch two replicas creating the same
   account at the same moment (also a 409).
4. The admin can't delete their own account, and the last `ADMIN` can't be deleted or demoted
   (409, ADR-015). The check locks every ADMIN row, so two requests on the two replicas can't each
   remove "one of the two" last admins.
5. Deleting a user deletes their refresh tokens in the same transaction (`ON DELETE CASCADE`).

## Endpoints

All need `Authorization: Bearer <ADMIN access token>`. Every error body is
`application/problem+json`.

| Method and path | Request | Success | Errors |
|---|---|---|---|
| `POST /api/users` | `{"username","email","fullName","password","role"}` | 201, `Location: /api/users/{id}`, user | 400 invalid field or password over 72 bytes, 409 username or email taken |
| `GET /api/users?role=&page=&size=` | `role` optional; `page` ≥ 0 (default 0); `size` 1–100 (default 20) | 200 page, sorted by username | 400 unknown role or bad page/size |
| `GET /api/users/{id}` | | 200 user | 400 id not a UUID, 404 |
| `PUT /api/users/{id}` | `{"email","fullName","role","password"?}` | 200 user | 400, 404, 409 email taken / last ADMIN demoted / edited by another request at the same time |
| `DELETE /api/users/{id}` | | 204 | 400, 404, 409 own account / last ADMIN |

`GET /api/users/me` and `GET /api/users/ping` (auth.md) are literal paths and are not taken as an id.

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

## Proof (dev stack, 2026-12-13)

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

## Known limits

- **Deleting a `TRAVEL_MANAGER` who still has travels is not blocked yet.** ADR-015 asks `user` to
  check with `travel` first and answer 409; that needs travel CRUD (TP-20) and comes in TP-16 part 2,
  with the reassign endpoint and the `user.deleted` event (that user's bookings deleted, same consumer as `travel.deleted` in
  [booking-api.md](booking-api.md)).
- **A deleted or demoted user's access token works until it expires** (at most 15 minutes):
  services check tokens without calling `user` (ADR-013).
- **A duplicate caught by the database** (the two-replica race) answers a generic "username or
  email already used" instead of naming the field.
