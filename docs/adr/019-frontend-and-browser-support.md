# ADR-019: Frontend and browser support

- **Status:** Accepted (how the frontend is served is still to decide)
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

**Serving the frontend.** Still to decide: Caddy serves the built files directly, or a small nginx container does. Either way, the SPA only talks to the gateway.

## Not adopted

- **Bootstrap's own JavaScript.** It changes the page outside Angular's control. ng-bootstrap gives the same components written for Angular.
- **Karma and Jasmine.** Angular has moved away from Karma. Vitest is faster and is the new default.
- **Testing in Chrome only.** The brief names Firefox too.

## Consequences

- The dashboard is tested in both browsers on every deploy.
- The Angular, ng-bootstrap and Bootstrap versions must stay compatible. We update them together.
- The OpenAPI page gives the auditor a live list of every endpoint.
