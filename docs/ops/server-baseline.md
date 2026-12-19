# Server baseline (OCI instance)

Measured 2026-12-02 (TP-3), before Travel-Plan was deployed. Raw output: `free -h`, `df -h /`, `nproc`, `docker stats --no-stream`.

## Explain it in the audit

1. **The host:** one OCI instance, 4 vCPU, 23 GiB RAM (+ 4 GiB swap), 193 GB disk (2026-12-02).
2. **It is shared.** The buy-01 application, the CI stack and Caddy run on it too. The buy-01
   containers have no memory limit.
3. **Room was made first (TP-3).** Nexus and buy-01's test MongoDB were stopped, not deleted. That
   freed about 2.5 GiB, and buy-01's CI is frozen as a result.
4. **CPU is the tighter limit** during builds: CI builds at most 2 modules in parallel (TP-7).
5. **If memory runs short,** the next lever is stopping the buy-01 application. Not decided yet.

## Host

| Resource | Value |
|---|---|
| vCPU | 4 |
| Memory | 23 GiB (+ 4 GiB swap, 92 MiB used) |
| Disk `/` | 193 GB, 32 GB used (17%) |

## What runs on it

| Group | Containers | Memory (approx.) |
|---|---|---|
| buy-01 app | frontend, api-gateway, discovery-server, user/product/order/cart/media services, mongodb | ~3.8 GiB |
| CI (shared by buy-01 and Travel-Plan) | Jenkins controller, frontend agent, backend agent, SonarQube, sonar-db | ~4.8 GiB |
| Edge | caddy | ~26 MiB |

The buy-01 service containers have no memory limit (they report the full 23.41 GiB host limit). SonarQube is the largest single consumer at 2.9 of 4 GiB.

## Cleanup done in TP-3

| Container | Memory | Why it ran | Action |
|---|---|---|---|
| `nexus` (sonatype/nexus3:3.98.1) | 1.95 GiB | buy-01 CI: Maven mirror for all dependencies + artifact/image publishing | Stopped, `restart=no` |
| `jenkins-mongo-test-1` (mongo:7) | 0.59 GiB | buy-01 CI: throwaway MongoDB for backend tests | Stopped, `restart=no` |
| `whoami` (traefik/whoami) | — | Leftover test container, exited 5 weeks earlier | Removed |

Nothing was deleted: the containers and their volumes (`nexus_data`, mongo-test data) remain.

**Consequence:** buy-01's **CI is frozen** (its Maven builds resolve through Nexus; its backend tests use mongo-test). The deployed buy-01 application keeps running. To run a buy-01 build again: `docker start nexus jenkins-mongo-test-1`.

**Caution for TP-8:** `mongo-test` is a service in the Jenkins compose file. Rebuilding Jenkins must start only the named services (`docker compose up -d jenkins agent-backend agent-frontend`), otherwise `mongo-test` is recreated and started.

## Result

| | Before | After |
|---|---|---|
| Memory used | 11 GiB | 9.4 GiB |
| Memory available | 11 GiB | 14 GiB |

About 2.5 GiB freed for Travel-Plan.

## Notes for capacity planning

- Travel-Plan runs everything ×2 (ADR-003). buy-01's Spring services use 450–620 MiB each, so 12+ JVMs plus PostgreSQL, Neo4j, RabbitMQ, Vault and the observability stack need several GiB; this is an estimate, measured for real when the stack first runs (TP-5/TP-25) and when deciding on-demand agents (CI8, Dec 4).
- 4 vCPU is the tighter limit during builds: hence at most 2 parallel module builds in CI (TP-7).
- If memory runs short, the next lever is stopping the buy-01 application (decision for later, not taken here).
