# ADR-012: Observability

- **Status:** Replaced by ADR-023
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for centralized logging, to monitor and trace requests across services. It suggests ELK, Loki or Prometheus with Grafana. The audit asks us to follow one request across several services.

We also need numbers to show load balancing and failover (ADR-003): requests per replica and error rate.

The server is shared, so memory is limited.

## Decision

We use the Grafana stack:

| Tool | Job |
|---|---|
| Alloy | Collects container logs and sends them to Loki |
| Loki | Stores logs |
| Tempo | Stores traces |
| Prometheus | Stores metrics |
| Grafana | Shows logs, traces and metrics in one place |

**Logs.** Every service writes JSON logs to stdout. Each log line has the trace id. Alloy reads the container logs. No service writes log files.

**Traces.** The gateway starts a trace. Every service sends its traces to Tempo with OTLP. The `traceparent` header goes along with every call between services. It also goes through RabbitMQ events (ADR-005). We keep every trace (sampling 1.0), because traffic is low.

**Metrics.** Prometheus finds the replicas through Eureka (`eureka_sd`). It scrapes each one's `/actuator/prometheus`. New replicas are picked up with no config change.

**Access.** Grafana is at `grafana.ayoubnachti.dev`, behind TLS and a login. The other tools have no public address. They are only on the internal `obs` network (ADR-017).

**How we show it in the audit:** we copy the `traceparent` of a response and open it in Tempo. We see the path (gateway → booking → travel), then jump to the matching logs in Loki.

## Not adopted

- **ELK (Elasticsearch, Logstash, Kibana).** Elasticsearch alone needs several GiB of memory. The Grafana stack is much lighter.
- **Sampling only part of the traces.** Not needed at our traffic. Any request we pick in the audit must have a trace.
- **A fixed list of targets in Prometheus.** It would break each time we change a replica count.

## Consequences

- One request can be followed across services, including through RabbitMQ.
- Five more containers to run, secure and update. They use about 1 GiB of memory together.
- Grafana is a public page. It needs a strong admin password stored in Vault (ADR-016).
