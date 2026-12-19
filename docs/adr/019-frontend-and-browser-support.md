# ADR-019: Frontend and browser support

- **Status:** Accepted (completed 2026-12-10 in TP-25: how the frontend is served; amended 2026-12-18 in TP-38: browser tests and API docs cut, see the end)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for an Admin Dashboard with a responsive, modern UI that works in Firefox and Chrome. It asks for unit tests for every feature and asks us to justify our libraries.

The audit tests the admin CRUD through the dashboard. The API must also be easy to explore.

## Decision

**Framework.** Angular 22, with Bootstrap 5.3.8 for layout and styles, and ng-bootstrap 21 for components (modals, dropdowns, date pickers). Versions are in ADR-006.

**Unit tests.** Vitest, the default test runner in Angular 22.

**Browser tests.** Playwright runs a smoke test in Chromium and Firefox after every deploy on `main` (ADR-009). This proves the two browsers the brief names.

**Responsive.** Bootstrap's grid and breakpoints. We check small screens by hand and in Playwright.

**API docs.** Each service publishes its OpenAPI spec with springdoc. The gateway combines them on one page at `/docs`. Only an admin can open it (ADR-013).

**Library choices** are explained in a table in the docs, one line per library.

**Serving the frontend (decided 2026-12-10, TP-25).** A small `web` container serves the built files with Caddy (`caddy:2.11.9-alpine`, the image we already pin for the shared Caddy). The shared Caddy sends `/api/*` to the gateways and every other path to `web`. Paths that are not files get `index.html`, so Angular routes work on reload. The SPA calls the API on the same site, so there is no CORS. Details: `docs/ops/deploy.md`.

## Not adopted

- **nginx for the SPA.** It works as well, but it is one more image to pin and a second config language. Caddy is already pinned and explained.
- **The shared Caddy serving the files itself.** Its container belongs to the host, not to this project (ADR-011). Mounting our files into it would mean changing the host's Compose file on every deploy.

- **Bootstrap's own JavaScript.** It changes the page outside Angular's control. ng-bootstrap gives the same components written for Angular.
- **Karma and Jasmine.** Angular has moved away from Karma. Vitest is faster and is the new default.
- **Testing in Chrome only.** The brief names Firefox too.

## Consequences

- The dashboard is tested in both browsers on every deploy.
- The Angular, ng-bootstrap and Bootstrap versions must stay compatible. We update them together.
- The OpenAPI page gives the auditor a live list of every endpoint.

## Amendment (TP-38, 2026-12-18): Dec 11 scope cut

- **No browser tests.** The Playwright smoke test in Chromium and Firefox (#34) was cut. Nothing in the repo records a test in Firefox or Chrome. Not verified. The consequence "tested in both browsers on every deploy" no longer holds.
- **Responsive:** Bootstrap's grid and breakpoints, as above. No automated check of small screens.
- **No API docs page.** The springdoc OpenAPI page at `/docs` (#35) was cut. The consequence "the OpenAPI page gives the auditor a live list of every endpoint" no longer holds. Endpoints are listed by hand in `docs/auth.md`, `docs/users-api.md`, `docs/booking-api.md` and `docs/payment-api.md`. The travel CRUD routes have no such page yet.
- **Unit tests:** Vitest, as planned. CI runs lint, format check, unit tests and build on every PR that touches `frontend/` (ADR-009 amendment).
- **Library table:** `docs/libraries.md` (TP-38).
