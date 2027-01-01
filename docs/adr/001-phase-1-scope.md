# ADR-001: Phase 1 scope

- **Status:** Accepted (amended 2026-12-18 in TP-38: Dec 11 scope cut; amended 2026-12-20 in TP-99: one repository for both phases; amended 2027-01-01 in TP-109: audits done, auto-deploy on again, see the end)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

Travel-Plan is phase 1 of a two-part project. It builds the infrastructure and an Admin Dashboard.

Phase 2 (Let's Travel) lives in its own repository and starts from this one. It adds features for travel managers and travelers, search, recommendations, payments and subscriptions.

Phase 1 is audited mid-December 2026. Phase 2 is due at the end of December 2026. There is no time to redo the data model or the security between the two.

## Decision

We design for phase 2 but only build phase 1.

We build these now because phase 2 needs them:

| What | Where |
|---|---|
| Three roles: `ADMIN`, `TRAVEL_MANAGER`, `TRAVELER`. Only `ADMIN` can call the API. | ADR-013 |
| Every travel has a manager (its owner). | ADR-002, ADR-015 |
| A `booking` service. A traveler is a `TRAVELER` user plus their bookings. | ADR-002 |
| Neo4j is set up with constraints and indexes, but holds no data. | ADR-008 |
| Payment methods with a sandbox test payment. | ADR-014 |

We do not build in phase 1:

- search (Elasticsearch);
- recommendations;
- subscriptions;
- pages for managers and travelers;
- API routes for non-admin roles.

We build every item in the brief, even the ones the audit sheet does not check. The audit sheet is our definition of done. It does not remove anything from the brief.

## Not adopted

- **Building phase 2 features now.** They would take time away from what the audit checks.
- **Skipping brief items the audit does not check.** The brief is the specification.
- **An admin-only data model (no roles, no travel owner).** It is faster now. But phase 2 would then need database migrations and a new security model in two weeks.

## Consequences

- Phase 2 adds services and opens routes per role. The `user` and `travel` tables and the JWT stay the same.
- Some code is only used by the admin for now (other roles, travel owner). It is still tested.
- Neo4j is empty in phase 1. This is a known risk against the "must use PostgreSQL and Neo4j" rule (ADR-008).

## Amendment (TP-38, 2026-12-18): Dec 11 scope cut

On 2026-12-11 some planned work was cut. Each cut is written in the ADR it changes:

| Cut | Issue | ADR |
|---|---|---|
| Sandbox test payment, webhooks, transactions | #21 | ADR-022 (replaces ADR-014) |
| Login rate limit and lockout | #14 | ADR-013 amendment |
| OpenAPI page at `/docs` | #35 | ADR-013 amendment |
| Image tag = tree hash | #31 | ADR-009 amendment |
| Playwright smoke test in Chromium and Firefox | #34 | ADR-009 and ADR-019 amendments |
| Nightly `pg_dump` | #30 | ADR-007 amendment |
| Loki, Alloy, Prometheus, dashboards | #33 | [ADR-023](023-observability.md) (replaces ADR-012) |

Two lines above change:

- **"Payment methods with a sandbox test payment"** is now payment method records only (ADR-022).
- **"We build every item in the brief"** no longer fully holds. The brief asks to integrate payment providers such as Stripe and PayPal. We only store method records: no money moves and no provider API is called (ADR-022).

## Amendment (TP-99, 2026-12-20): one repository for both phases

The Context says that phase 2 lives in its own repository. This changes: **phase 2 continues in this repository.**

**Why.** Phase 2 is due on December 31. A second repository needs its own Jenkins job, SonarQube projects, Vault setup and deploy. That work adds nothing the audit checks. Every phase 1 fix would also have to be made twice.

**How we keep phase 1 safe.**

- Phase 1 is the tag `travel-plan-v1.0`. Its code can always be read and deployed from there.
- The server stays on that tag until the phase 1 audits end. The automatic deploy is paused ([deploy.md](../ops/deploy.md#jenkins)).
- A phase 1 fix starts from the tag, not from `main`.

**Not adopted: a second repository.** It separates the two phases clearly, but it costs days we do not have.

**What it costs.** `main` no longer shows phase 1 alone. For the phase 1 audit, use the tag.

The rest of this ADR does not change. The phase 2 endpoints, events and pages are in [contracts.md](../contracts.md).

## Amendment (TP-109, 2027-01-01): audits done

The phase 1 audits are done. The server runs phase 2 since 2027-01-01, and the automatic deploy is on again.
