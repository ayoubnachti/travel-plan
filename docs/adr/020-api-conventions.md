# ADR-020: API conventions

- **Status:** Accepted (amended 2026-12-19 in TP-38: no OpenAPI docs; amended 2026-12-30 in TP-105: 402, no version in the URL; see the end)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

Six services expose APIs through one gateway (ADR-002). Without shared rules, each service would shape its paths and errors its own way.

The audit checks that the admin CRUD handles errors correctly. A bad input must never give a 500.

## Decision

### Paths

**The same path from the browser to the service.**

- The gateway routes `/api/<resource>/**` to `lb://<service>`, without changing the path.
- The service's controller is mapped at the same path: `/api/<resource>`.
- No prefix is added or removed on the way (no `StripPrefix`).

Example: `GET /api/users/42` is the same path in the browser, the gateway, the `user` service, the logs and the OpenAPI docs.

### Errors

**Every error uses the ProblemDetail format** (RFC 9457, `application/problem+json`). This applies to every service, to security errors (401, 403), and to the gateway's fallbacks (ADR-003).

| Case | Status |
|---|---|
| Invalid input (validation, bad JSON, wrong type) | 400 |
| No token, or invalid or expired token | 401 |
| Valid token, wrong role | 403 |
| Resource not found | 404 |
| Conflict: delete blocked, edit conflict, travel full | 409 |
| Service down (no live replica, or the gateway can't connect) | 503 |
| Replica too slow (gateway response timeout, 5 s) | 504 |
| No route for the path (gateway) | 404 |

**A 500 only means a real bug.** It still uses ProblemDetail and never shows a stack trace.

Every service has one shared error handler, so no controller builds error bodies by hand. Each status in the table is covered by tests.

## Not adopted

- **Removing the prefix at the gateway (`StripPrefix`).** Paths would differ between the gateway, the service and the docs. Harder to debug and to explain.
- **A custom error format per service.** The frontend would need a different parser for each service.
- **Letting unexpected input fall through as a 500.** It hides the real cause and fails the audit check.

## Consequences

- One path to search for in logs, traces and docs.
- The frontend reads every error the same way and can show a clear message.
- Spring Security's default 401 and 403 responses must be replaced so they also return ProblemDetail.

## Amendment (TP-38, 2026-12-19): no OpenAPI docs

The example above names "the OpenAPI docs". They don't exist: the OpenAPI page (#35) was cut on
2026-12-11, and no service has springdoc (ADR-019 and ADR-006 amendments). The rule is unchanged:
the path is the same in the browser, the gateway, the service and the logs. The API pages are in
`docs/` ([users-api.md](../users-api.md), [booking-api.md](../booking-api.md),
[payment-api.md](../payment-api.md)).

## Amendment (TP-105, 2026-12-30): 402, and no version in the URL

- New status: 402, only when PayPal refuses a payment, or its order has expired. The traveler
  starts again with a new payment ([contracts.md](../contracts.md) sections 1, 4 and 5).
- Our paths have no version (`/api/bookings`, not `/api/v1/bookings`). There is one client, our
  web app, in the same repo and released together. Fields can be added, never renamed or removed.
  If an outside client appears, we add `/api/v1`.
