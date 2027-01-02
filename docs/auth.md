# Authentication and authorization

How login and access control work (ADR-013). Errors follow ADR-020 (ProblemDetail).
Built in TP-13 (`user` service) and TP-15 (the gateway and every other service check tokens too).
Opened to the three roles in TP-99. Who can call each route: [contracts.md](contracts.md#9-who-can-call-what).

## Explain it in the audit

1. The `user` service is the only one that can create tokens: it signs them with an RSA private
   key (RS256) that only it can read from Vault (`secret/user/jwt`).
2. Login gives a 15-minute **access token** (a JWT with the user id and role) and a 7-day
   **refresh token** in an `HttpOnly` cookie. The browser's JavaScript never sees the refresh token.
3. Every request carries the access token. The service checks the signature, the expiry and the
   issuer twice: at the gateway, then again in the service (user, travel, booking, payment). The
   gateway stops there. The service also checks the **role**: no token is 401, a role that is not
   allowed is 403. `ADMIN` includes `TRAVEL_MANAGER`, which includes `TRAVELER`. A route that nobody
   opened needs `ADMIN`.
4. When the access token expires, the client calls `/api/auth/refresh`: the used refresh token is
   revoked and a new one is issued (rotation). If an already-used refresh token comes back, it was
   stolen: every session of that user is revoked.
5. The database stores only BCrypt password hashes and SHA-256 hashes of refresh tokens.
6. Anyone can sign up, and always becomes a `TRAVELER`. The request has no role field, so a `role`
   sent in the body does nothing. Only an admin creates managers and admins.

## Endpoints

All behind the gateway at `https://travel.ayoubnachti.dev` (dev: `http://127.0.0.1:8080`).

| Method and path | Access | Request | Success | Errors |
|---|---|---|---|---|
| `POST /api/auth/register` | open | JSON `{"username","email","fullName","password"}`, same rules as [users-api.md](users-api.md#fields) | 201, the user is logged in: same body and cookie as login | 400 invalid field, 409 username or email taken |
| `POST /api/auth/login` | open | JSON `{"username","password"}` | 200 `{"accessToken","tokenType":"Bearer","expiresIn":900}` + refresh cookie | 400 blank/invalid body, 401 bad credentials |
| `POST /api/auth/refresh` | open (cookie) | refresh cookie | 200 same body + new cookie | 401 missing/unknown/expired/revoked/reused token (cookie cleared) |
| `POST /api/auth/logout` | open (cookie) | refresh cookie | 204, cookie cleared | never fails |
| `GET /api/users/me` | any role | `Authorization: Bearer <token>` | 200 `{"id","username","role"}` | 401 no/invalid/expired token |
| `DELETE /api/users/me` | any role | `Authorization: Bearer <token>` | 204, refresh cookie cleared | 401, 404, 409 last ADMIN / manager with travels (TP-110) |
| `GET /api/{users,travels,bookings,payment-methods}/ping` | ADMIN | `Authorization: Bearer <token>` | 200 service + instance id | 401, 403 (load-balancing check, README) |
| `GET /.well-known/jwks.json` | internal only | | 200 public key (JWK Set) | not routed by Caddy or the gateway |

Every error body is `application/problem+json` (RFC 9457). A 401 from a protected API also has a
`WWW-Authenticate: Bearer` header (the 401s of login and refresh don't: they aren't about a Bearer
token). The open `/api/auth/*` routes ignore any `Authorization` header, so a client can send its
expired access token along with a refresh call without being refused.

## Tokens

| | Access token | Refresh token |
|---|---|---|
| Format | JWT, RS256, header `kid` = RFC 7638 thumbprint of the public key | 32 random bytes, base64url |
| Lifetime | 15 minutes | 7 days, renewed on every refresh |
| Claims | `iss=travel-plan-user`, `sub` = user id, `role`, `preferred_username`, `iat`, `exp` | none (opaque) |
| Where the client keeps it | memory only (SPA) | cookie `refresh_token`: `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/auth` |
| Stored by the server | not stored | SHA-256 hash in `user_db.refresh_tokens` (docs/schema.md) |
| Ends | at `exp` | logout, rotation, reuse detection, or after 7 days |

**Why the refresh token is not a JWT:** it must be looked up in the database anyway (rotation and
logout). A random value can't be mistaken for an access token by a resource server, and it doesn't
depend on the signing key.

**Both `user` replicas** read the same key from Vault, so a token from one replica is valid on the
other, and the `kid` is the same on both. Two refreshes of the same token at the same moment can't
both succeed: the row is locked (`SELECT ... FOR UPDATE`), and the second one is treated as reuse
(see Known limits).

## Checks in every service (TP-15, TP-99)

| Where | What it checks | Open without a token |
|---|---|---|
| Gateway (WebFlux) | signature, expiry, issuer on every `/api/**` route, not the role; anything else refused, `/internal/**` included | `POST /api/auth/{register,login,refresh,logout}`, its own `/actuator/health` |
| `user`, `travel`, `booking`, `payment` | the same again (a request that skips the gateway is refused), then the role | `user`: the auth routes + JWKS; all: `/actuator/health` (container check, not routed) |

- **Public key:** the gateway and the services read `user`'s JWKS at
  `http://user:8080/.well-known/jwks.json` (env `USER_JWKS_URI`), inside the Docker network. Caddy
  and the gateway never route it. `user` is the Docker DNS name of both replicas. The key is fetched
  on the first request that has a token (not at startup, so start order doesn't matter), then cached
  in memory for 5 minutes (Spring Security default). One `user` replica down doesn't stop token
  checks. Not chosen: `lb://user` through Eureka, which keeps a dead replica listed for up to ~2
  minutes and needs a load-balanced client in every service.
- **Same rules everywhere:** claim `role` → authority `ROLE_<role>`, issuer `travel-plan-user`, same
  401/403 ProblemDetail bodies (the gateway has a reactive copy of the handlers).
- **Roles:** each service has one `RoleHierarchy` bean in its `SecurityConfig`, so
  `hasRole("TRAVELER")` also lets managers and admins in. Opening a route is one line there; the
  gateway does not change. Open to the three roles since TP-99: `GET /api/users/me`,
  `GET /api/users/names`, `GET /api/travels` and `GET /api/travels/{id}`; since TP-110:
  `DELETE /api/users/me` (delete my own account, [users-api.md](users-api.md)).
- **Payments (TP-105):** `GET /api/payments/config` and `POST /api/payments` are open to the three
  roles; the payment is the token's user, never a field of the body. `/api/payment-methods/**`
  stays `ADMIN` only. `POST /internal/payments/{id}/capture` and `/refund` are called by `booking`
  only: the gateway refuses `/internal/**`, so they are reached inside the Docker network, with the
  caller's token forwarded (`TRAVELER` and up; a manager's or the admin's token for a cancel).
  PayPal never receives our token: the PayPal client sends only PayPal's own credentials
  ([payment-api.md](payment-api.md)). The full list: [contracts.md](contracts.md#9-who-can-call-what).
- **Not reachable from outside:** only Caddy publishes ports (80/443); it sends `/api/*` to the
  gateways and everything else to the Angular app. The services, `user`'s JWKS and every actuator
  are only on the internal Docker networks (`compose.yaml` publishes no ports, docs/ops/deploy.md).
- **Deploy check:** `POST /api/auth/refresh` without a cookie must answer 401 ProblemDetail. Only
  `user` gives that answer (the gateway lets the route through), so it proves Caddy → gateway →
  `user` without needing a token.
- **Tests:** each service has a `SecurityTest` (gateway: `GatewaySecurityTest`): no token 401, a role
  that is not allowed 403, an allowed one 200 (gateway: every role is routed), changed / expired /
  other-key token 401. A new controller is ADMIN-only without extra code; its tests send
  `TestSecurity.token("ADMIN")`.

### Proof (dev stack, 2026-12-11)

Fresh `scripts/dev-up.sh`, 2 replicas of every service, logged in as the seeded ADMIN:

```
$ for p in users travels bookings payment-methods; do ...; done   # no token / ADMIN token
users            none=401 admin=200
travels          none=401 admin=200
bookings         none=401 admin=200
payment-methods  none=401 admin=200
$ curl -s -X POST http://127.0.0.1:8080/api/auth/refresh          # the deploy check: answered by user
{"detail":"The session has expired. Please log in again.","status":401,"title":"Unauthorized"}
$ curl -s -H "Authorization: Bearer ${TOKEN}x" http://127.0.0.1:8080/api/travels/ping   # changed token
{"type":"about:blank","title":"Unauthorized","status":401,"detail":"Missing, invalid or expired access token."}
$ curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/actuator/env            # gateway actuator
401
$ docker stop travel-plan-user-1    # one user replica down: the key is cached
$ for i in 1 2 3 4; do curl ... -H "Authorization: Bearer $TOKEN" .../api/travels/ping; done
200 200 200 200
```

At that time every API was ADMIN only. The live 403 came with users CRUD (TP-16, 2026-12-13): a real `TRAVELER` token gets 403 from
`users`, `travels`, `bookings` and `payment-methods` ([users-api.md](users-api.md#proof-dev-stack-2026-12-13)).

## Seeded ADMIN

On start, if no `ADMIN` account exists, `user` creates `admin` with the password from Vault
`secret/user/admin`. Both replicas start together; if both try, the database's unique username
stops the second one, which logs "created by the other replica". README "Log in" says where to read
the password. Changing the password in Vault later doesn't change the existing account.

## Known limits

- **Logout doesn't end the access token.** It stays valid until its `exp` (at most 15 minutes):
  services check tokens without calling `user` (ADR-013 consequence). The same goes for a deleted account
  (TP-110): its access token works until `exp`, though `user` answers 404 for it.
- **No limit on sign-ups.** Anyone can create accounts as fast as the API answers, and there is no
  email check: the address can be wrong or someone else's. A 409 also tells that a username or an
  email is already used.
- **No login rate limit or lockout.** Cut on 2026-12-11 (#14 closed, not planned). Passwords are
  BCrypt hashes and the seeded ADMIN password is 48 random characters, but nothing slows down
  repeated guesses. ADR-013 planned it.
- **A JWKS fetch can wait up to ~30 s** if `user` hangs (Spring's default client timeouts, in the
  gateway and every service). Only the first request after start or a cache expiry fetches the key.
  Shorter timeouts need a custom `RestTemplate`, which is deprecated for removal (CI refuses the
  warning).
- **Service-to-service HTTP calls** forward the caller's `Authorization` header, or they get 401.
  Booking does this for its calls to `travel` and `user` ([booking-api.md](booking-api.md)), `user`
  for its call to `travel` and `travel` for its call to `user` (manager checks,
  [users-api.md](users-api.md)): they act with the caller's token and have no service identity of
  their own.
- **Changing a password** goes through `PUT /api/users/{id}` (ADMIN, [users-api.md](users-api.md)); it
  revokes that user's refresh tokens. There is no self-service password change in phase 1.
- **Two refreshes of the same token at once end every session of that user.** The second request
  waits for the row lock, then finds a revoked token, which looks like reuse of a stolen token. Two
  browser tabs refreshing at the same moment can cause it: the user logs in again. The frontend
  avoids it by running one refresh at a time (one shared in-flight request). A grace window was not
  added: it would let a stolen token be replayed within that window.
- **Expired refresh rows are not deleted.** They are tiny and revoked/expired rows can't be used;
  a cleanup job can come later.
