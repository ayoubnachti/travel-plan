# Server baseline (OCI instance)

Measured 2026-12-02 (TP-3), before Travel-Plan was deployed. Raw output: `free -h`, `df -h /`, `nproc`, `docker stats --no-stream`.
Measured again on 2026-12-19, with Travel-Plan running: see [Measured 2026-12-19](#measured-2026-12-19-travel-plan-running-after-tp-32).
Measured again on 2027-01-01, with phase 2 running: see [Measured 2027-01-01 (phase 2)](#measured-2027-01-01-phase-2).
Measured again on 2027-01-02, under load after the change to 512M: see the last section, [Measured 2027-01-02](#measured-2027-01-02-under-load-after-512m-tp-109).

## Explain it in the audit

1. **The host:** one OCI instance, 4 vCPU, 23 GiB RAM (+ 4 GiB swap), 193 GB disk (2026-12-02).
2. **It is shared.** The buy-01 application, the CI stack and Caddy run on it too. The buy-01
   containers have no memory limit.
3. **Room was made first (TP-3).** Nexus and buy-01's test MongoDB were stopped, not deleted. That
   freed about 2.5 GiB, and buy-01's CI is frozen as a result.
4. **CPU is the tighter limit** during builds: CI builds at most 2 modules in parallel (TP-7).
5. **If memory runs short,** the next lever is stopping the buy-01 application. Not decided yet.
6. **Measured again on 2026-12-19,** with everything running: about 11.9 GiB used by containers
   (Travel-Plan 5.4 GiB, CI 3.9 GiB, buy-01 2.6 GiB). Grafana was at 93% of its 512M at idle, so its
   limit is now 768M. The Spring services sit at 68–95% of their 384M at idle (`user` is the
   highest): a JVM sizing fact, not changed in TP-38. **Measured again on 2027-01-01, with phase 2**
   ([last section](#measured-2027-01-01-phase-2)): Travel-Plan uses 7.2 GiB of its 9.8 GiB limits
   (22 containers). `user`, `travel`, `booking` and `payment` sit at 93–96% of their 384M, `catalog`
   at 83%, Elasticsearch at 88% of 1G. The host had 8.2 GiB available and 1.7 of 4 GiB swap used.
7. **After the change to 512M (TP-109, 2027-01-02),** measured under load
   ([last section](#measured-2027-01-02-under-load-after-512m-tp-109)): those five services sit at
   70–81% of 512M. Travel-Plan uses 7.55 GiB of its 11.56 GiB limits.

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

- Travel-Plan runs everything ×2 (ADR-003). buy-01's Spring services use 450–620 MiB each, so 12+ JVMs plus PostgreSQL, Neo4j, RabbitMQ, Vault and the observability stack need several GiB; this is an estimate, measured for real when the stack first runs (TP-5/TP-25) and when deciding on-demand agents (CI8, Dec 4). Measured: Travel-Plan uses 5.4 GiB ([2026-12-19](#measured-2026-12-19-travel-plan-running-after-tp-32)) and 7.2 GiB with phase 2 ([2027-01-01](#measured-2027-01-01-phase-2)).
- 4 vCPU is the tighter limit during builds: hence at most 2 parallel module builds in CI (TP-7).
- If memory runs short, the next lever is stopping the buy-01 application (decision for later, not taken here).

## Measured 2026-12-19 (Travel-Plan running, after TP-32)

`docker stats --no-stream`, about 11:40, Grafana and Tempo up 22 minutes, before the Grafana limit
change. Used / limit as Docker reports them.

### Travel-Plan

| Container | Used | Limit | % of limit |
|---|---|---|---|
| `travel-plan-user-1`, `-user-2` | 363.3, 365.0 MiB | 384M each | 95%, 95% |
| `travel-plan-travel-1`, `-travel-2` | 340.4, 342.2 MiB | 384M each | 89%, 89% |
| `travel-plan-booking-1`, `-booking-2` | 326.0, 326.3 MiB | 384M each | 85%, 85% |
| `travel-plan-payment-1`, `-payment-2` | 310.4, 304.2 MiB | 384M each | 81%, 79% |
| `travel-plan-discovery-1`, `-discovery-2` | 265.2, 266.3 MiB | 384M each | 69%, 69% |
| `travel-plan-gateway-1`, `-gateway-2` | 263.6, 259.7 MiB | 384M each | 69%, 68% |
| `travel-plan-grafana-1` | 477.0 MiB | 512M | **93%** |
| `travel-plan-tempo-1` | 205.9 MiB | 512M | 40% |
| `travel-plan-neo4j-1` | 653.3 MiB | 1G | 64% |
| `travel-plan-postgres-1` | 206.4 MiB | 512M | 40% |
| `travel-plan-rabbitmq-1` | 160.7 MiB | 512M | 31% |
| `travel-plan-vault` | 44.9 MiB | 256M | 18% |
| `travel-plan-web-1` | 14.4 MiB | 64M | 22% |
| **Total (19 containers)** | **5.4 GiB** | **7.8 GiB** | |

Added by phase 2 (TP-101). **Dev numbers, not server numbers:**
Docker Desktop, 4 CPU / 5.8 GiB, 2026-12-21, `docker stats --no-stream` with the dev stack idle.
Server numbers: [Measured 2027-01-01 (phase 2)](#measured-2027-01-01-phase-2).

| Container (dev) | Used | Limit | % of limit |
|---|---|---|---|
| `travel-plan-catalog-1`, `-catalog-2` | 226.1, 229.8 MiB | 384M each | 59%, 60% |
| `travel-plan-elasticsearch-1` | 402.6 MiB | 1G (heap 512m) | 39% |

With them the Travel-Plan limits add up to about 9.5 GiB (22 containers).

### All groups

| Group | Containers | Used |
|---|---|---|
| Travel-Plan | the 19 above | 5.4 GiB |
| CI (Jenkins, SonarQube) | `jenkins-sonarqube-1` 2.34 GiB / 4 GiB, `jenkins-jenkins-1` 953.6 MiB / 1.5 GiB, `jenkins-agent-frontend-1` 300.4 MiB / 2 GiB, `jenkins-agent-backend-1` 223.9 MiB / 3 GiB, `jenkins-sonar-db-1` 124.4 MiB / 512 MiB | 3.9 GiB (limits 11 GiB) |
| buy-01 | `cart-service` 413.5, `api-gateway` 394.8, `product-service` 384.9, `order-service` 384.3, `media-service` 376.1, `discovery-server` 311.1, `user-service` 264.0, `mongodb` 102.2, `frontend` 6.8 MiB | 2.6 GiB |
| Edge | `caddy` 21.6 MiB | 21.6 MiB |
| **All containers** | 34 | **11.9 GiB** of 23 GiB |

The buy-01 containers and Caddy have no memory limit: Docker reports 23.41 GiB, the whole host.

Notes:

- **Grafana was at 93% of 512M at idle** (no restart, not OOM-killed). Its limit was raised to 768M
  (`app_grafana_memory`, [deploy.md](deploy.md), "Memory limits").
- **The Spring services sit at 68–95% of their 384M at idle**; `user` is the highest at 95%. This is
  a JVM sizing fact to record, not changed in TP-38.

## Measured 2027-01-01 (phase 2)

First phase 2 deploy, commit `338d1fd`. `docker stats --no-stream`, 39 minutes after the start,
before the demo data. Used / limit as Docker reports them.

| Container | Used | Limit | % of limit |
|---|---|---|---|
| `travel-plan-user-1`, `-user-2` | 366.3, 366.7 MiB | 384M each | 95%, 96% |
| `travel-plan-travel-1`, `-travel-2` | 365.6, 366.0 MiB | 384M each | 95%, 95% |
| `travel-plan-booking-1`, `-booking-2` | 366.2, 367.5 MiB | 384M each | 95%, 96% |
| `travel-plan-payment-1`, `-payment-2` | 356.6, 355.4 MiB | 384M each | 93%, 93% |
| `travel-plan-catalog-1`, `-catalog-2` | 318.1, 317.3 MiB | 384M each | 83%, 83% |
| `travel-plan-discovery-1`, `-discovery-2` | 273.2, 299.3 MiB | 384M each | 71%, 78% |
| `travel-plan-gateway-1`, `-gateway-2` | 286.7, 276.7 MiB | 384M each | 75%, 72% |
| `travel-plan-elasticsearch-1` | 905.2 MiB | 1G (heap 512m) | 88% |
| `travel-plan-neo4j-1` | 680.8 MiB | 1G | 66% |
| `travel-plan-grafana-1` | 409.4 MiB | 768M | 53% |
| `travel-plan-tempo-1` | 326.4 MiB | 512M | 64% |
| `travel-plan-postgres-1` | 186.3 MiB | 512M | 36% |
| `travel-plan-rabbitmq-1` | 156.3 MiB | 512M | 31% |
| `travel-plan-vault` | 60.1 MiB | 256M | 23% |
| `travel-plan-web-1` | 17.9 MiB | 64M | 28% |
| **Total (22 containers)** | **7.2 GiB** | **9.8 GiB** | |

Host: 15 of 23 GiB used, 8.2 GiB available, 1.7 of 4 GiB swap used.

Elasticsearch and `catalog` are now measured on the server, not only in dev. `app_spring_memory`
is not changed here.

## Measured 2027-01-02 (under load, after 512M, TP-109)

After the Spring containers went from 384M to 512M (`app_spring_memory`, ADR-021 amendment), server
on commit `633db11`. `docker stats --no-stream` at 11:46:54 UTC, in the middle of the load test
(50 users, k6 on the server: [load-test.md](load-test.md)). Raw output:
`loadtest/results/server-after-512m-stats.txt` (not committed). Used / limit as Docker reports them.

| Container | Used | Limit | % of limit |
|---|---|---|---|
| `travel-plan-user-1`, `-user-2` | 413.8, 414.7 MiB | 512M each | 81%, 81% |
| `travel-plan-travel-1`, `-travel-2` | 395.4, 408.2 MiB | 512M each | 77%, 80% |
| `travel-plan-booking-1`, `-booking-2` | 406.1, 406.2 MiB | 512M each | 79%, 79% |
| `travel-plan-payment-1`, `-payment-2` | 366.7, 357.9 MiB | 512M each | 72%, 70% |
| `travel-plan-catalog-1`, `-catalog-2` | 385.8, 384.2 MiB | 512M each | 75%, 75% |
| `travel-plan-gateway-1`, `-gateway-2` | 330.7, 320.1 MiB | 512M each | 65%, 63% |
| `travel-plan-discovery-1`, `-discovery-2` | 316.6, 312.6 MiB | 512M each | 62%, 61% |
| `travel-plan-elasticsearch-1` | 908.2 MiB | 1G (heap 512m) | 89% |
| `travel-plan-neo4j-1` | 679.4 MiB | 1G | 66% |
| `travel-plan-grafana-1` | 287.5 MiB | 768M | 37% |
| `travel-plan-tempo-1` | 245.0 MiB | 512M | 48% |
| `travel-plan-postgres-1` | 203.9 MiB | 512M | 40% |
| `travel-plan-rabbitmq-1` | 127.5 MiB | 512M | 25% |
| `travel-plan-vault` | 49.6 MiB | 256M | 19% |
| `travel-plan-web-1` | 16.1 MiB | 64M | 25% |
| **Total (22 containers)** | **7.55 GiB** | **11.56 GiB** | |

Host: 15 of 23 GiB used, 8.1 GiB available, 2.1 of 4 GiB swap used.

Compared with the same moment of the 384M run (2027-01-01, `server-before-384m-stats.txt`):
`user`, `travel`, `booking`, `payment` and `catalog` were at 90–96% of 384M and are now at 70–81%
of 512M. The `travel` and `booking` containers had written 165–195 MB to disk each, and now 0 B.
Host swap used went from 2.4 to 2.1 GiB. The k6 container itself used 42.4 MiB.
