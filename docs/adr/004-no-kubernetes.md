# ADR-004: No Kubernetes

- **Status:** Accepted (amended 2026-12-18 in TP-38: bonuses after the Dec 11 cut; amended 2027-01-02 in TP-109: deploy outage; see the end)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for Docker and Ansible. Kubernetes is only a bonus.

We have one OCI server (4 vCPU, 23 GiB RAM, arm64). It also runs another app (buy-01) and our Jenkins and SonarQube. The audit is mid-December 2026.

## Decision

We run the system with Docker Compose. Ansible deploys it on the server.

- Replica counts are Ansible variables (for example `replicas.travel: 2`).
- Ansible writes them into the Compose files and starts the services.
- To scale a service, we change its variable and run the playbook again. Only that service changes.

We drop the Kubernetes bonus.

## Not adopted

- **Kubernetes or k3s.** It adds a control plane and a lot of setup on a server that is already shared. The time is better spent on what the audit checks.
- **Autoscaling (HPA).** It needs Kubernetes. A fixed number of replicas is enough for the audit.
- **Jenkins agents on Kubernetes.** No cluster to run them on.

## Consequences

- Scaling is manual: change a variable, run the playbook.
- No autoscaling.
- A deploy recreates both replicas of a service together. That service is down for a short time (ADR-011).
- No Kubernetes bonus points. We aim for the other bonuses instead: documentation, end-to-end tests, observability.

## Amendment (TP-38, 2026-12-18): bonuses after the Dec 11 cut

The last consequence named three bonuses. Where they stand:

- **Documentation:** TP-38.
- **End-to-end tests:** cut. The Playwright smoke test (#34) is closed as not planned.
- **Observability:** reduced to request tracing with Tempo and Grafana (#32, merged in #95). Logs in Loki, metrics in Prometheus and dashboards (#33) are cut. Decision: [ADR-023](023-observability.md); how to follow a request: [docs/observability.md](../observability.md).

Two points of the decision were built differently:

- **Replica counts:** two variables, not one per service. `gateway_replicas` (`infra/ansible/inventories/prod/group_vars/oci.yml`) and `app_service_replicas`, shared by every business service (`infra/ansible/roles/app/defaults/main.yml`). Eureka is two named services, `discovery` and `discovery-2`, not replicas.
- **A deploy recreates every Spring container at once**, not only the changed service. Measured on the server: about 40 s of errors (`docs/ops/failover.md`, "Known limits").

## Amendment (TP-109, 2027-01-02): the deploy outage is now about 2 minutes

The "about 40 s of errors" above was measured on 2026-12-14, before phase 2. With 14 Spring
containers at 512M, recreating them all under load gave **2 min 12 s of errors** (9 × 502 and
1,050 × 503 from Caddy, no 504). Likely cause, not proven: 14 Java services start together on 4
shared CPUs. Don't merge to `main` shortly before or during a demo: every merge deploys. Details:
[docs/ops/failover.md](../ops/failover.md), "k6 runs on the server, phase 2".
