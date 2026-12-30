# Architecture decisions

An ADR (Architecture Decision Record) explains one important choice: the problem, what we chose, what we did not choose, and what it costs.

Each ADR has the same parts: Context, Decision, Not adopted, Consequences.

| ADR | Title | Status |
|---|---|---|
| [001](001-phase-1-scope.md) | Phase 1 scope | Accepted (amended in TP-38: Dec 11 scope cut; in TP-99: one repository for both phases) |
| [002](002-service-boundaries.md) | Service boundaries | Accepted (amended in TP-38) |
| [003](003-load-balancing-and-failover.md) | Load balancing and failover | Accepted (amended in TP-28; Caddy to two gateways tested 2026-12-14) |
| [004](004-no-kubernetes.md) | No Kubernetes | Accepted (amended in TP-38) |
| [005](005-cross-service-consistency.md) | Cross-service consistency | Accepted |
| [006](006-versions.md) | Versions | Accepted (amended in TP-38) |
| [007](007-postgresql-layout.md) | PostgreSQL layout | Accepted (amended in TP-38: no backups; in TP-105: the payments table) |
| [008](008-neo4j-in-phase-1.md) | Neo4j in phase 1 | Accepted (known risk) |
| [009](009-ci-cd.md) | CI/CD | Accepted (amended in TP-38: pipeline as built) |
| [010](010-ci-home-and-tool-access.md) | CI home and tool access | Accepted (amended in TP-29) |
| [011](011-ansible.md) | Ansible | Accepted (amended in TP-23, TP-26, TP-38) |
| [012](012-observability.md) | Observability | Replaced by ADR-023 |
| [013](013-authentication-and-authorization.md) | Authentication and authorization | Accepted (amended 2026-12-11: Dec 11 scope cut; in TP-99: routes open per role) |
| [014](014-payments.md) | Payments | Replaced by ADR-022 |
| [015](015-deleting-managers.md) | Deleting managers | Accepted |
| [016](016-tls-and-secrets.md) | TLS and secrets | Accepted (amended in TP-24, TP-25, TP-38) |
| [017](017-hardening-and-patching.md) | Hardening and patching | Accepted (amended in TP-27, TP-23, TP-38) |
| [018](018-git-workflow.md) | Git workflow | Accepted (amended in TP-38: admin can bypass in a PR) |
| [019](019-frontend-and-browser-support.md) | Frontend and browser support | Accepted (amended in TP-25, TP-38: no browser tests, no API docs page) |
| [020](020-api-conventions.md) | API conventions | Accepted (amended in TP-38: no OpenAPI docs; in TP-105: 402, no version in the URL) |
| [021](021-container-images-and-compose-layout.md) | Container images and Compose layout | Accepted (amended in TP-25) |
| [022](022-payments.md) | Payments | Accepted (replaces ADR-014; amended in TP-105: real payments with PayPal) |
| [023](023-observability.md) | Observability | Accepted |

## Adding or changing an ADR

- A new ADR takes the next number: `NNN-short-title.md`.
- It goes in the same PR as the change it explains.
- Ayoub signs off every ADR.
- We do not rewrite an old decision. A new ADR replaces it, and the old one gets the status "Replaced by ADR-NNN".
- Add the new ADR to the table above.
