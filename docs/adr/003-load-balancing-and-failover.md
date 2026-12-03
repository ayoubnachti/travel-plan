# ADR-003: Load balancing and failover

- **Status:** Accepted (Caddy to two gateways still to be tested)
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
