# Load balancing and failover

Every service runs two replicas. When one dies, the gateway stops sending it requests and
clients see no error. Decision: ADR-003 (amended in TP-28). Error format: ADR-020.
High traffic without a failure (50 users, every action under 5 s): [load-test.md](load-test.md).

## Explain it in the audit

1. A client calls Caddy, Caddy calls one of the two gateways, the gateway calls one replica of
   the service. The gateway finds the replicas in Eureka (two Eureka servers that copy each
   other) and takes turns between them (round robin).
2. Every response says which replica answered: the `X-Instance-Id` header (the Eureka id, never
   the IP address). The load test counts it.
3. When a replica is killed, three things protect the request:
   - the gateway checks every replica's `/actuator/health` **every second** and stops using one
     that doesn't answer 200;
   - the gateway gives up connecting after **1 s** (a killed container's address doesn't refuse,
     it stays silent) and **retries on the other replica**, waiting 0.25 s, 0.5 s, then 1 s
     between tries;
   - Eureka removes the dead replica after about **25 s** (it used to take about 3 minutes).
4. Only reads (`GET`) are retried, on any connection error with the replica: refused, no answer
   within 1 s, or reset while the replica was answering (killed mid-request). A `GET` changes
   nothing, so running it again on the other replica is safe. Writes are never retried: a write
   cut mid-answer may already have run.
5. When every replica of a service is gone, only that service's routes fail, fast, with a 503
   ProblemDetail. The other services keep working.

## What happens when a replica is killed

| Time after `docker kill` | What happens |
|---|---|
| 0 s | Requests sent to the dead replica fail to connect (refused, or silent until the 1 s timeout). The gateway retries them on the other replica after a short wait. |
| ≤ 2 s | The gateway's health check gets no answer (1 s timeout): the replica leaves the gateway's list. From now on every request goes to the live replica first time. |
| ~25 s | Eureka expires the replica's lease (2 × 10 s, see below) and removes it at the next 5 s eviction run. The other services' lists drop it within 5 s. |
| restart | The new replica registers within ~5 s of being healthy. The gateway sees it at its next refresh (≤ 5 s) and first health check (≤ 1 s). |

## Settings and why

| Where | Setting | Value (default) | Why |
|---|---|---|---|
| all services | `eureka.instance.lease-renewal-interval-in-seconds` | 5 (30) | Heartbeat. |
| all services | `eureka.instance.lease-expiration-duration-in-seconds` | 10 (90) | Eureka 2.0.6 counts it twice: `Lease.renew()` adds it and `isExpired()` adds it again. So 20 s (default 180 s: the ~2–3 minutes seen in TP-5). |
| all services | `eureka.client.registry-fetch-interval-seconds` | 5 (30) | How often a client reloads the list. |
| all services | `eureka.client.(initial-)instance-info-replication-interval-seconds` | 5 (30 / 40) | A new replica registers within 5 s instead of 40 s, and the startup rate limiter (2 × 60 / interval updates per minute) stops dropping the update. |
| discovery | `eureka.server.eviction-interval-timer-in-ms` | 5000 (60000) | How often expired leases are removed. |
| discovery | `eureka.server.use-read-only-response-cache` | false (true) | Answer from the live registry, not a copy refreshed every 30 s. |
| discovery | `eureka.server.registry-sync-retries` | 1 (0) | A restarted Eureka copies the other one's list instead of starting empty. |
| gateway | `spring.cloud.loadbalancer.configurations` | `health-check` | Health check of each replica, see below. Needs `spring-boot-webclient` (not in the webflux starter since Boot 4); `GatewayFailoverConfigTest` fails if it's missing. |
| gateway | `spring.cloud.loadbalancer.health-check.interval` | 1s (25s) | Also the timeout of one check. |
| gateway | `…health-check.refetch-instances(-interval)` | true, 5s (false, 25s) | Without it the list from Eureka is read once and new replicas are never used. |
| gateway | `spring.cloud.gateway.server.webflux.httpclient.connect-timeout` | 1000 ms (Netty ~30 s) | A killed container's address stays silent: without it a request hung 30 s. |
| gateway | `…httpclient.response-timeout` | 5s (none) | A stuck replica gives a 504 instead of a hanging request. Not retried. |
| gateway | `default-filters: Retry` (one filter) | `GET`, 3 retries on `IOException`, backoff 0.25 s → 1 s | See "Explain it", point 4. Only one Retry filter: two filters share one attempt counter on the request and each counts every failure, so each gets about half its retries (found with k6, see Proof). |

All names and defaults were checked in the sources: Spring Cloud Netflix 5.1.0, Eureka 2.0.6,
Spring Cloud Gateway 5.1.0, Spring Cloud Commons 5.1.0 (load balancer), Compose 5.5.1.

## How to run the test

`scripts/failover-test.sh` runs `loadtest/failover.js` in the k6 container (`grafana/k6:2.4.0`):
6 virtual users loop over 5 `GET`s, one per service, as the admin: `/api/users`, `/api/travels/ping`,
`/api/bookings/ping`, `/api/payment-methods/ping` and, for `catalog`, a search
(`/api/search/travels?q=sahara&size=5`; `catalog` has no ping route). Search was added in TP-109: the runs
under "Proof" dated before 2027-01 used the first 4 only. After 15 s it runs the kill command you give it. The
summary goes to `loadtest/results/<name>.txt` (not committed; the numbers are copied below): every answer counted by service, status and
replica, the list of non-200 answers with their time, and the k6 summary. The test fails if
any request failed (`http_req_failed` threshold `rate==0`).

```bash
# Dev (Git Bash, stack up with scripts/dev-up.sh; the password comes from .env)
scripts/failover-test.sh dev-kill-user "docker kill travel-plan-user-1"
dc start user

# Server (from the laptop; refresh the Tailscale SSH check first with: ssh ubuntu@oci-demo true)
BASE_URL=https://travel.ayoubnachti.dev ADMIN_PASSWORD='<secret/user/admin>' \
  scripts/failover-test.sh server-kill-gateway "ssh ubuntu@oci-demo docker kill travel-plan-gateway-1"
ssh ubuntu@oci-demo docker start travel-plan-gateway-1

# Server, deploy outage: recreate every Spring container at once under load (sudo: Compose reads
# the root-only Vault login files)
DURATION=3m KILL_AFTER=30 BASE_URL=https://travel.ayoubnachti.dev \
  scripts/failover-test.sh server-recreate "ssh ubuntu@oci-demo 'cd /opt/travel-plan/app && sudo docker compose up -d --force-recreate --wait discovery discovery-2 gateway user travel booking payment catalog'"
```

The server password is `secret/user/admin` in Vault (`docs/ops/vault-server.md`, "Admin commands
by hand"). Without `ADMIN_PASSWORD` the script refuses any target but the local gateway.

A killed container is not restarted by Docker (a `docker kill` counts as a manual stop): start it
again by hand.

## Proof

### Dev, kill one `user` replica (2026-12-13, laptop, curl loop)

Before k6 was added, the test was 6 parallel `curl` loops for 45 s on `GET /api/users`,
`docker kill travel-plan-user-1` after 5 s.

| Version | Requests | Errors | Notes |
|---|---|---|---|
| TP-5, defaults, no retry | — | about half, for ~2 min | 500s until Eureka dropped the replica |
| Faster Eureka only | 1 per second | first request hung ~30 s, then 503 | Eureka dropped the replica after 24 s; no connect timeout yet |
| + health check 2 s, 2 retries, 1 s connect timeout | 3,068 / 3,438 | 4 / 3 × 503 | retries landed on the dead replica again before it left the list |
| **+ health check 1 s, 3 retries, backoff (final)** | **3,646** | **0** | 1 request > 1 s; `user-1` 183 answers until the kill, `user-2` 3,463 |

### k6 runs, final version (2026-12-14, dev, laptop)

`scripts/failover-test.sh`, 6 virtual users for 60 s, each looping over 4 `GET`s (one per service),
the kill 15 s after the start. Docker Desktop on Windows, both replicas of every service running.

| Run | What was killed | Requests | Not 200 | Latency | Result |
|---|---|---|---|---|---|
| `dev-kill-user` | `docker kill travel-plan-user-1` | 33,505 (~555/s) | **0** | p95 22 ms, p99 40 ms, max 1.28 s | `user-1` answered 546 requests, then `user-2` took all of them. Every other service split ~50/50 between its replicas. |
| `dev-kill-discovery` | `docker kill travel-plan-discovery-1` | 42,837 (~713/s) | **0** | p95 16 ms, p99 29 ms, max 231 ms | Routing doesn't wait for Eureka: the gateway uses its own copy of the list. Both Eureka servers listed the same instances afterwards. |
| `dev-stop-payment` | `docker stop` both `payment` replicas | 44,504 | **9,036 × 503**, all `payment-methods` | — | The first 503 came less than 2 s after the stop (graceful shutdown), then only fast 503 ProblemDetails (~200 per second). `users`, `travels` and `bookings`: 11,126 × 200 each, no error. One service down doesn't touch the others. |

The `http_req_failed` threshold passes on the two kill runs and fails on the `payment` run, as it
should: that run proves the 503s stay on `payment-methods`.

### k6 runs that found problems (2026-12-14, dev)

**Two Retry filters (before the fix):** 27,957 requests (~465 per second, p95 28 ms, p99 50 ms),
**1 × 503** 1.7 s after the kill. Gateway log: `ConnectTimeoutException … after 1000 ms`, and the
request took ≤ 1.34 s, so it was tried only twice. Cause: the read filter and the write filter each
counted the failure on the shared attempt counter, so the read filter stopped after 1 retry instead
of 3. Fixed with one Retry filter.

**One Retry filter for every method on `ConnectException` only:** 29,141 requests (~482 per
second), **2 × 500** about 1 s after the kill. Gateway log: `java.net.SocketException: Connection
reset`: two requests were in flight on the killed replica. A reset is an `IOException` but not a
`ConnectException`, so it was not retried, and the gateway's error handler turned it into a 500.
Fixed: the retry covers every `IOException` (`GET` only), and the handler answers 503 for one.

### k6 runs on the server (2026-12-14, `https://travel.ayoubnachti.dev`, commit `c202ba9`)

Same script, from the laptop through Caddy (k6 6 virtual users; ~55–130 requests per second over
the internet).

| Run | What was done | Requests | Not 200 | Latency | Result |
|---|---|---|---|---|---|
| `server-kill-gateway` | `docker kill travel-plan-gateway-1` after 15 s (60 s run) | 8,029 | **0** | p95 59 ms, p99 100 ms, max 324 ms | Caddy retried on `travel-plan-gateway-2`. Closes ADR-003's "Caddy to two gateways still to be tested". |
| `server-recreate` | recreate all 7 Spring containers at once (`docker compose up -d --force-recreate`), what a deploy does after the build (3 min run) | 9,933 | **102** (502/503, ~25 per service) | failed requests waited ~5 s | **Outage ≈ 41 s**: first error 10 s after the recreate started (old containers stopping), last 51 s after. Then every service answered from its new replicas. Was ~55 s on 2026-12-10 (`deploy.md`). |

During the recreate both gateways are down at the same time, so Caddy has nowhere to send a
request: it retries for 5 s (`lb_try_duration`), then answers 502 or 503 itself. The faster Eureka
timings removed the wait for the gateways' next refresh; the ~40 s left is the JVMs starting on
the server. Only a rolling update (one replica at a time) would remove it: known limit below.

The first real deploy of TP-28 (branch `feat/TP-28-failover`, 2026-12-14) ran with `failed=0`, both
Caddy checks passed. Its load test didn't measure anything (wrong admin password, the script now
refuses to start in that case), so the recreate run above is the deploy measurement.

### k6 runs on the server, phase 2 (2027-01-02, commit `633db11`)

Same script, from the laptop through Caddy, now with 5 `GET`s (search on `catalog` added). The
server runs 14 Spring containers at 512M each (TP-109).

| Run | What was done | Answers | Not 200 | Latency | Result |
|---|---|---|---|---|---|
| `server-kill-catalog` | `docker kill travel-plan-catalog-1` after 15 s (60 s run) | 6,455 | **0** | p95 63.4 ms, p99 74.6 ms, max 1.85 s | The killed replica answered 153 searches, the other one 1,138. |
| `server-kill-gateway` | `docker kill travel-plan-gateway-1` after 15 s (60 s run) | 6,530 | **0** | p95 62.3 ms, p99 74.4 ms, max 500.7 ms | Caddy used the other gateway. The restarted `catalog-1` was serving again (650 searches). |
| `server-recreate` | recreate all 14 Spring containers at once, what a deploy does (3 min run) | 5,770 | **1,059**: 9 × 502, 1,050 × 503, **no 504** | slowest successful request 3.33 s | **2 min 12 s of errors**, 11:57:18 to 11:59:30 UTC. The recreate started at 11:57:08. |

The recreate outage was 41 s on 2026-12-14 and is now 2 min 12 s. The likely cause, not proven: 14
Java services start together on 4 shared CPUs. The errors are still Caddy's own 502/503 (no
`X-Instance-Id`): no gateway was up to answer.

**Cold start, quiet restart (2027-01-02, 12:01–12:04 UTC, no load).** Recreating the 14 Spring
containers took 2 min 9.6 s until all were healthy. Start time of each service, from its log:

| Service | Started in |
|---|---|
| `discovery` | about 10 s |
| `gateway` | 57 s |
| `catalog` | 69–71 s |
| `payment` | 78–81 s |
| `user` | 83–84 s |
| `travel` | 84–87 s |
| `booking` | 89–91 s |

Then the first call of each action, from the laptop: **all 200, 115 to 957 ms**. The slowest:
upcoming travels 957 ms, search 629 ms, autocomplete 595 ms, traveler login 446 ms. The second
call: 72 to 462 ms. Only the first login calls waited, 4 s in total on 502/503, before the gateways
knew the new replicas.

So a cold-start 504 (the gateway's 5 s response timeout) does not happen, on dev or on the server.
No warm-up code is needed.

## Known limits

- **One server.** Replicas protect against a crashed process, not against the server going down.
  PostgreSQL, Neo4j, RabbitMQ and Caddy have one instance each.
- **No circuit breaker** (ADR-003 amendment). When every replica of a service is down, each
  request still tries to connect (≤ 1 s plus the retry waits) before the 503.
- **The gateway's retry doesn't avoid the replica it just tried.** The load balancer only skips the
  previous replica for requests that carry a "retryable" context, and the gateway's requests
  don't. The backoff and the 1 s health check make up for it (0 errors measured).
- **Writes are not retried.** A `POST`, `PUT`, `PATCH` or `DELETE` sent to the dead replica in
  the first 1–2 s after a kill (before the health check drops it) fails fast with a 503. The
  client can send it again. Retrying writes only on a refused connection would be safe, but it
  needs a second Retry filter, and two filters break each other's attempt count.
- **A `GET` is not retried on a 500** (a bug in the service) **or after the 5 s response
  timeout** (504).
- **A request can take up to ~6 s** in the first seconds after a kill (4 tries × 1 s + 1.75 s of
  waits). In the final run only 1 request out of 3,646 took more than 1 s.
- **Eureka self-preservation is off**, so a network problem between a service and Eureka removes
  a live replica after ~25 s. On one Docker host this is not expected.
- **A deploy means about 2 minutes of errors** (measured 2 min 12 s on the server on 2027-01-02,
  with 14 Spring containers; 41 s on 2026-12-14, ~55 s on 2026-12-10). Every
  container is recreated at once, both gateways included (no rolling update). During that time
  the errors come from Caddy (502/503, its own error page, not ProblemDetail): no gateway is up to
  answer. A rolling update was left out on purpose (TP-28 decision): Compose can't replace one
  replica at a time. **Don't merge to `main` shortly before or during a demo:** every merge deploys.
