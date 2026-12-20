# ADR-013: Authentication and authorization

- **Status:** Accepted (implemented in TP-13 for the `user` service: [docs/auth.md](../auth.md). Refresh token lifetime set to 7 days; reuse of a revoked refresh token revokes every session of that user. Gateway and every service check tokens since TP-15. Amended 2026-12-11, see below. Amended 2026-12-20 in TP-99: routes open per role)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for secure login to the Admin Dashboard, with JWT or OAuth2. The audit checks that:

- every service API is only open to an admin;
- authentication is solid and access is based on roles.

Phase 2 opens some routes to travel managers and travelers (ADR-001). The design must allow that without a rewrite.

## Decision

**Roles.** Every user has one role: `ADMIN`, `TRAVEL_MANAGER` or `TRAVELER`. In phase 1, every API route needs `ADMIN`, with three exceptions:

- login (it is how you get a token);
- token refresh (it uses the refresh cookie);
- payment provider webhooks (protected by the provider's signature, ADR-014).

**Tokens.** The `user` service issues the tokens.

- The access token is a JWT, signed with RS256 (a private key). It lasts 15 minutes. It holds the user id and role.
- The private key is stored in Vault (ADR-016). Both `user` replicas read the same key, so tokens stay valid across replicas and redeploys.
- The `user` service publishes its public key on a JWKS endpoint. Other services use it to check tokens. Only `user` can sign tokens.
- The refresh token is in an `httpOnly` cookie. Each refresh gives a new refresh token and cancels the old one.
- The Admin SPA keeps the access token in memory only, not in `localStorage`.

**Checks in two places.**

- The gateway checks the token and the role before it routes a request.
- Every service checks the token again, as an OAuth2 resource server. A request that skips the gateway is still refused.

**Login protection.** Login attempts are rate-limited. An account is locked for a while after too many failed logins.

**What is public.** The gateway only routes `/api/**`. The API docs (`/docs`) need `ADMIN`. Actuator, the Eureka page and the RabbitMQ page are not routed at all.

**First admin.** A seeded ADMIN account exists on a fresh start. The README explains how to log in with it.

**How we show it in the audit:** for each service, no token gives 401, a `TRAVELER` token gives 403, and an `ADMIN` token gives 200. A changed token is refused. An expired token is refreshed. Too many failed logins lock the account.

## Amendment (2026-12-11, TP-15 and the Dec 11 scope cut)

- **How services get the public key:** from `http://user:8080/.well-known/jwks.json` inside the Docker network, not through Eureka (`lb://user`). Both `user` replicas answer on that name, and the key is cached, so one replica down doesn't matter. Details: [docs/auth.md](../auth.md).
- **Open routes:** only login, refresh and logout. There are no payment webhooks any more (payments are methods CRUD only).
- **No `/docs` route:** OpenAPI aggregation (#35) was cut.
- **No login rate limit or lockout:** #14 was cut. It is a known limit in docs/auth.md.

## Amendment (TP-99, 2026-12-20): routes open per role

Phase 2 opens the API to travel managers and travelers.

- **Roles include each other.** `ADMIN` includes `TRAVEL_MANAGER`, which includes `TRAVELER`. The token still holds one role. Each service knows the order (a `RoleHierarchy` bean).
- **The gateway checks the token only.** It no longer checks the role. The rule "who can do what" often depends on who owns the data, and only the service knows that. Two copies of the same list would also drift apart.
- **Each service checks the role, then the owner.** A route that nobody opened needs `ADMIN`. So a forgotten rule closes a route, it does not open it.
- **Sign-up is open.** A new account is always a `TRAVELER`. The request has no role field.

**What it costs.** A request with the wrong role now reaches the service before it is refused. A missing check in a service is no longer caught by the gateway. The tests of each service check the 403.

The list of routes and roles is in [contracts.md](../contracts.md#9-who-can-call-what).

## Not adopted

- **HS256 (one shared secret).** Every service that can check a token could also create one.
- **An identity server (Keycloak).** One more heavy service to run and secure. Our needs are simple.
- **Tokens in `localStorage`.** Any script injected into the page could read them.
- **Checks at the gateway only.** Anyone who reaches a service directly would get in.

## Consequences

- Phase 2 only has to open routes per role. Tokens and roles stay the same.
- If `user` is down, nobody can log in or refresh. Requests with a valid access token still work until it expires.
- After logout, an access token stays valid for up to 15 minutes. This is the cost of short tokens with no lookup on every request.
- A page refresh needs a call to the refresh endpoint, because the access token is only in memory.
