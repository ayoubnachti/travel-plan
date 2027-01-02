# ADR-003: Load balancing and failover

- **Status:** Accepted. Amended 2026-12-14 (TP-28) and 2027-01-02 (TP-109: deploy outage), see the end. Caddy to two gateways tested on the server (2026-12-14).
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for several replicas of each service, with load balancing and failover. The audit checks this under load: we kill one replica and the system must keep answering.

We measured the starting point in TP-5, with default settings and no retry. We killed one of the two `user` replicas. The gateway then answered `200, 500, 200, 500...`. Half of the requests failed with a 500 for up to about 2 minutes. That is the time Eureka needs to notice the dead replica and tell the gateway.

## Decision

**Two of everything.** Every service runs two replicas: `gateway`, `discovery` and the four business services. The count is a variable, so we can change it (ADR-004).

**Eureka as the registry.** Two Eureka servers that copy each other's data. Self-preservation is off, so dead replicas are removed instead of kept.

**Spring Cloud LoadBalancer picks the replica.** Calls use `lb://<service>`. The load balancer takes the list from the Eureka client.

**No second cache.** We set `spring.cloud.loadbalancer.cache.enabled: false` in every service. The Eureka client already caches the list. A second cache would keep dead replicas longer. The Spring Cloud Commons docs recommend this setup.

**Shorter Eureka timings.** The defaults (30 s heartbeat, 90 s expiry, 30 s caches) are too slow. We shorten them in the load balancing ticket and measure the result.

**The gateway retries.** It retries a request on another replica when:

- the connection fails, or
- the replica answers 502, 503 or 504.

It only retries `GET` requests. Retrying a `POST` could create the same record twice.

**Circuit breaker.** The gateway uses Resilience4j. When a service keeps failing, the gateway stops calling it for a short time. It returns a fast 503 with a ProblemDetail body (ADR-020). Other services keep working.

**Caddy sends traffic to both gateways.** This still needs a short test.

**How we prove it:** we run a load test (k6) from a laptop and kill one replica during the run. Grafana shows requests per replica and the error rate. Each response has an `X-Instance-Id` header that shows which replica answered.

## Not adopted

- **One Eureka server.** If it goes down, no service can find another one.
- **Retry on every method.** A retried `POST` or `DELETE` could run twice.
- **Keeping the load balancer cache.** It adds a second delay before a dead replica is dropped.
- **A separate load balancer (nginx, HAProxy) between the gateway and the services.** Eureka and the load balancer client already do this job, and replicas are added without config changes.

## Consequences

- When one replica dies, users get no 500. Requests go to the other replica.
- When all replicas of one service die, only that service's routes fail, with a fast 503.
- Everything runs on one server. Replicas protect against a crashed process, not against the server going down.
- PostgreSQL, Neo4j and Caddy have one instance each (ADR-007, ADR-008).
- Two replicas of everything use more memory. Each JVM has a memory limit (ADR-021).

## Amendment (TP-28, 2026-12-14)

What we built differs from the plan above in these points. Details, settings and numbers:
`docs/ops/failover.md`.

**The gateway checks each replica's health.** Eureka alone is too slow. Even with short timings, it
keeps a dead replica for about 25 s. During that time half of the requests go to the dead replica,
and a retry can pick it again. So the gateway's load balancer calls `/actuator/health` on every
replica every second. It only uses replicas that answer 200.

**Retry reads on any connection error, with waits.** Only `GET` is retried, as planned. It is
retried when the connection to the replica fails, times out (1 s) or is reset while the replica
answers (a replica killed mid-request). A 500 or a response timeout is not retried. Up to 3
retries, waiting 0.25 s, 0.5 s, then 1 s. Without the wait, a replica that was just killed refuses
at once, and all retries are used up before the health check drops it. One Retry filter only:
with two (one for reads, one for writes), they share one attempt counter and each gets about half
its retries. So writes are not retried; a write in the 1–2 s after a kill can get a fast 503.

**No circuit breaker.** Not built. With the health check and a 1 s connect timeout, a service with
no live replica already fails fast with a 503 ProblemDetail, and only on its own routes. A circuit
breaker would add a library and more settings for little gain. Known limit.

**Eureka timings.** Heartbeat 5 s, lease 10 s, client refresh 5 s, eviction every 5 s, no
read-only cache. Eureka counts the lease twice, so a dead replica is expired after 20 s, not 10 s.

**Proof without Grafana.** Grafana comes later (TP-32). The k6 test counts every answer by service,
status and `X-Instance-Id`, and fails if any request failed. Results: one `user` replica killed
under load, 33,505 requests, 0 errors; one Eureka server killed, 0 errors; one gateway killed
behind Caddy on the server, 0 errors; both `payment` replicas stopped, 503 only on `payment`.

**Deploys still cause a short outage.** All containers are recreated at once, both gateways
included. Measured on the server: about 40 s of errors (was ~55 s). A rolling update is not built.

The two Eureka servers are now real: `discovery` and `discovery-2`, each one the other's peer.

## Amendment (TP-109, 2027-01-02): the deploy outage is now about 2 minutes

The "about 40 s of errors" above was measured on 2026-12-14, before phase 2. With 14 Spring
containers at 512M, recreating them all under load gave **2 min 12 s of errors** (9 × 502 and
1,050 × 503 from Caddy, no 504). Likely cause, not proven: 14 Java services start together on 4
shared CPUs. Don't merge to `main` shortly before or during a demo: every merge deploys. Details:
[docs/ops/failover.md](../ops/failover.md), "k6 runs on the server, phase 2".
