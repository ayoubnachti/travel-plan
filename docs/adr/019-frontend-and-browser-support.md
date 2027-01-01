# ADR-019: Frontend and browser support

- **Status:** Accepted (completed 2026-12-10 in TP-25: how the frontend is served; amended 2026-12-18 in TP-38: browser tests and API docs cut; amended 2026-12-31 in TP-129: theme, layouts and lazy routes, see the end)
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

## Amendment (TP-129, 2026-12-31): new look, two layouts, lazy routes

**Theme.** Bootstrap is now built from Sass with our theme (`frontend/src/styles.scss`), not loaded as
`bootstrap.min.css`. The theme sets the colours (primary `#3a36c9`, dark `#17163b`), the radius and
the font. Components use `var(--bs-*)` and `var(--tp-*)`, with no colour written in a component.
Still Bootstrap 5.3.8 and ng-bootstrap 21, and still no Bootstrap JavaScript.

**Font.** Figtree, from `@fontsource-variable/figtree` `5.3.1` (ADR-006). The font files are in the
build. Nothing is loaded from another site.

**Two layouts, chosen by role, not by page.**

- Traveler: a light top bar with Browse, My trips and My profile.
- Travel manager and admin: a fixed dark sidebar from the `lg` breakpoint, with the links in two
  groups (Manage, My travel). They keep it on Browse, My trips and My profile too.
- Below `lg`, every role gets the hamburger and the drawer. Only one menu can be used at a time.
- "Skip to content" is the first thing to focus on every page.

**Responsive tables.** Back-office tables sit in a box that scrolls sideways when needed. On
Travels, Subscribers, Users and Payment methods, a box narrower than 36rem shows each row as a card.
It is the same `<table>`, with explicit ARIA roles. Dashboard tables only scroll.

**Lazy routes.** Every page except login and register is loaded with `loadComponent`.

| | Initial bundle (raw) | Transfer size |
|---|---|---|
| Before (L10 branch) | 756 kB | |
| After (TP-129, `npm run build`, 2026-12-31) | 609.85 kB | 121.56 kB |

The budgets in `angular.json` did not change. The 500 kB warning is still there: the build warns
that the initial bundle is 109.85 kB over it. The 1 MB error limit is met.

**Travel photos.** Five WebP photos are in the build (`frontend/public/img/destinations/`), one per
demo destination: Imlil, Merzouga, Fes, Essaouira, Chefchaouen. Each is 1440×810, from 34 kB to
196 kB. All come from Wikimedia Commons; authors and licences are in
`frontend/public/img/CREDITS.md` and under the photo on the details page. Any other destination
gets a generated cover: a zellige pattern, one of four theme colours picked from the name, and the
name in large text. A photo that fails to load gets the same cover.

### Not adopted

- **Tabler's CSS.** `tabler.min.css` (`@tabler/core` 1.8.8) is 779,658 bytes, against 232,111 bytes
  for `bootstrap.min.css`. Our themed stylesheet is 234,011 bytes. Using Tabler's file instead would
  add about 546 kB, so the initial bundle would be about 1.16 MB, over the 1 MB error limit. This is
  worked out from the file sizes; we did not build it. We copied no template code.
- **One layout for every role.** Travelers need search first. Managers and admins need dense
  tables and a menu that is always there.

### Checked

- `npm run lint`, `npm run format:check`, `npm test` (50 files, 662 tests) and `npm run build`
  pass (2026-12-31).
- Chrome (headless), on the production build with the demo data: every menu page as traveler,
  manager and admin at 360 and 1440 px, with no sideways scroll. Keyboard only: skip link, sidebar,
  drawer, search suggestions, a form and a delete panel. `prefers-reduced-motion` removes the
  transitions and the smooth scroll.
- Outside requests on login, browse and travel details: only `www.sandbox.paypal.com` (PayPal SDK).
- Firefox: checked by hand by Ayoub, 2027-01-01.
