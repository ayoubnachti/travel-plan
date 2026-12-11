# Authentication and authorization

How login and access control work (ADR-013). Errors follow ADR-020 (ProblemDetail).
Built in TP-13 (`user` service). Resource servers in the other services: #15. Login rate limit and
lockout: #14.

## Explain it in the audit

1. The `user` service is the only one that can create tokens: it signs them with an RSA private
   key (RS256) that only it can read from Vault (`secret/user/jwt`).
2. Login gives a 15-minute **access token** (a JWT with the user id and role) and a 7-day
   **refresh token** in an `HttpOnly` cookie. The browser's JavaScript never sees the refresh token.
3. Every request carries the access token. The service checks the signature, the expiry and the
   issuer (today `user`; the other services in #15). Every API needs the `ADMIN` role in phase 1:
   no token is 401, another role is 403.
4. When the access token expires, the client calls `/api/auth/refresh`: the used refresh token is
   revoked and a new one is issued (rotation). If an already-used refresh token comes back, it was
   stolen: every session of that user is revoked.
5. The database stores only BCrypt password hashes and SHA-256 hashes of refresh tokens.

## Endpoints

All behind the gateway at `https://travel.ayoubnachti.dev` (dev: `http://127.0.0.1:8080`).

| Method and path | Access | Request | Success | Errors |
|---|---|---|---|---|
| `POST /api/auth/login` | open | JSON `{"username","password"}` | 200 `{"accessToken","tokenType":"Bearer","expiresIn":900}` + refresh cookie | 400 blank/invalid body, 401 bad credentials |
| `POST /api/auth/refresh` | open (cookie) | refresh cookie | 200 same body + new cookie | 401 missing/unknown/expired/revoked/reused token (cookie cleared) |
| `POST /api/auth/logout` | open (cookie) | refresh cookie | 204, cookie cleared | never fails |
| `GET /api/users/me` | ADMIN | `Authorization: Bearer <token>` | 200 `{"id","username","role"}` | 401 no/invalid/expired token, 403 other role |
| `GET /api/users/ping` | open (temporary) | | 200 instance id | used by the deploy check; locked in #15 |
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

## Seeded ADMIN

On start, if no `ADMIN` account exists, `user` creates `admin` with the password from Vault
`secret/user/admin`. Both replicas start together; if both try, the database's unique username
stops the second one, which logs "created by the other replica". README "Log in" says where to read
the password. Changing the password in Vault later doesn't change the existing account.

## Known limits

- **Logout doesn't end the access token.** It stays valid until its `exp` (at most 15 minutes):
  services check tokens without calling `user` (ADR-013 consequence).
- **`/api/users/ping` is open** until #15 changes the deploy check to a token-free health route.
- **No login rate limit or lockout yet:** #14.
- **No password change endpoint yet:** users CRUD is #16.
- **Two refreshes of the same token at once end every session of that user.** The second request
  waits for the row lock, then finds a revoked token, which looks like reuse of a stolen token. Two
  browser tabs refreshing at the same moment can cause it: the user logs in again. The frontend
  avoids it by running one refresh at a time (one shared in-flight request). A grace window was not
  added: it would let a stolen token be replayed within that window.
- **Expired refresh rows are not deleted.** They are tiny and revoked/expired rows can't be used;
  a cleanup job can come later.
