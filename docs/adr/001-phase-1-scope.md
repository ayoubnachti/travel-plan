# ADR-001: Phase 1 scope

- **Status:** Accepted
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
