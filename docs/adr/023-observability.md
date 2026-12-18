# ADR-023: Observability

- **Status:** Accepted
- **Date:** 2026-12-18
- **Deciders:** Ayoub (sign-off), Youssef

## Context

Travel-Plan needs to prove that one request can be followed across HTTP services and that
asynchronous events keep their origin trace. ADR-012 described a broader Grafana stack. That
broader scope is no longer adopted for this ticket. The confirmed TP-32 scope is minimal:
OpenTelemetry traces, Tempo, ECS trace fields in logs, and RabbitMQ trace continuity.

## Decision

### Tracing

Every Spring Boot service uses the Spring Boot 4.2 OpenTelemetry starter with sampling probability
`1.0`. Services export OTLP/HTTP traces to Tempo at `http://tempo:4318/v1/traces`.

HTTP calls from the gateway to the services and RabbitMQ messages carry the W3C `traceparent`. The
producer writes the current traceparent in the existing transactional Outbox row and RabbitMQ
message header. Booking extracts that context for `travel.deleted` and `user.deleted`: its consumer
span is a child of the producer's HTTP server span, in the same trace. A failed attempt marks the
consumer span as an error. Database calls are not traced (no JDBC spans, see Not adopted).

Only real traffic is traced, so traces stay readable and Tempo stays small at sampling 1.0:

- A small `ObservationPredicate` in each service drops `/actuator/**` and `/eureka/**` requests and
  the Eureka client's calls (no shared module, so one class per service).
- `@Scheduled` runs (the outbox relay) are not observed.
- Spring Security observations are off. The predicate runs before an observation has a parent, so
  the security spans inside a dropped health check became orphan root traces. Real traces lose the
  security steps, not the service hops.
- The OpenTelemetry starter's OTLP metrics push is off: metrics are out of scope.

### Logs

Every service writes ECS-compatible JSON to stdout through Spring Boot structured logging. Active
traces add `trace.id` and `span.id` from the Micrometer tracing context. No fake trace values are
generated for logs outside an active trace.

### Tempo

Tempo runs as a monolithic service on the `obs` network only, with no published port, even in dev.
It receives OTLP and keeps 7 days of traces in a persistent Docker volume.

### Grafana

Grafana is on `obs` only. Only a Tempo datasource is provisioned; no dashboards are created.
Local access uses `127.0.0.1:3000`. On the server Grafana publishes no port; access uses an SSH tunnel
to the container's address, like the other admin UIs (docs/ops/deploy.md).
On the server the Grafana admin password is read from Vault as `secret/infra/grafana` and passed
through a Docker secret file in the root-only secrets folder. In dev it comes from `.env` (through
`.secrets/`, written by `dev-up.sh`). It is not stored in Compose defaults or source control.

### Deployment

The existing Ansible app role deploys Tempo and Grafana alongside the application services. Re-runs
must be idempotent and report `changed=0` when configuration and containers are already correct.

## Not adopted

- Alloy.
- Loki.
- Prometheus `eureka_sd`.
- Grafana dashboards.
- Public Grafana subdomain.
- The TP-33 trace-continuity integration test.
- A new failover/load-balancing proof.
- JDBC spans (each database call as a span inside the trace). Spring Boot doesn't instrument JDBC;
  it needs an extra library whose version Boot doesn't manage. A phase 2 idea: the audit line (C8)
  is proven by gateway → service and travel → RabbitMQ → booking.

## Consequences

- Administrators can correlate HTTP and RabbitMQ spans in Tempo.
- JSON logs remain on stdout and expose real trace IDs when traced.
- Grafana adds one small internal service; only the Tempo datasource is provisioned.
- An SSH tunnel is required for Grafana access.
- Traces show the service hops, not the Spring Security steps or database calls.
- The `obs` network is not Docker-`internal`: making it internal waits until the SSH tunnel to a
  container on an internal network is verified. Known limits: docs/observability.md.
- The implementation can be verified without introducing the broader logs, metrics or dashboard stack.
