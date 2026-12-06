# ADR-017: Hardening and patching

- **Status:** Accepted (amended 2026-12-06 in TP-27: RabbitMQ on `data`, `obs` members, dev-only `devhost`)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks us to:

- keep databases and services on the internal network, or behind authentication;
- apply least privilege everywhere;
- patch dependencies and containers regularly.

## Decision

### Networks

Four Docker networks. Each container joins only the ones it needs.

| Network | Who is on it |
|---|---|
| `edge` | Caddy, gateway, Grafana |
| `app` | gateway, services, Eureka |
| `data` (internal, no internet) | services, PostgreSQL, Neo4j, RabbitMQ, Vault |
| `obs` | Alloy, Loki, Tempo, Prometheus, Grafana, services, gateway, Eureka |

The gateway is not on `data`, so it cannot reach any data store.

RabbitMQ is on `data`, not `app` (changed in TP-27). It needs no internet, and only the services use it. On `app`, the gateway and Eureka could reach it too.

**Local development is the one exception.** Docker cannot forward a published port into a container whose only network is internal. So `compose.dev.yaml` adds a normal network, `devhost`, to the data stores that publish a `127.0.0.1` port (Vault, PostgreSQL, Neo4j, the RabbitMQ UI). This file is never used on the server.

On the server, admin UIs are reached through an SSH tunnel to the container. Docker's docs say the host can still reach container IPs on an internal network. We check this on the server in TP-23.

**Only Caddy publishes ports** (80 and 443). Docker skips the `ufw` firewall for published ports, so the safe rule is to publish nothing else. The cloud firewall (OCI security list) only allows 22, 80 and 443.

### Containers

**Our service containers** (the Spring services and the frontend) all:

- run as a non-root user;
- drop all Linux capabilities (`cap_drop: ALL`);
- cannot gain new privileges (`no-new-privileges`);
- have a read-only file system, with a small in-memory `/tmp`;
- have a memory limit.

**Third-party containers** (PostgreSQL, Neo4j, RabbitMQ, Vault, Caddy, monitoring) follow the same rules as far as the image allows. Every exception is listed in `docs/ops/`, with its reason. For the data stores, see `docs/ops/data-stores.md`. For example, an image may need one capability back to switch to its own user, or a writable data volume.

### Patching

- **Dependabot** opens PRs for Maven, npm and Docker image updates. They go through the normal CI and review.
- **unattended-upgrades** installs Ubuntu security updates on the server.
- All versions are pinned (ADR-006), so updates only come through these PRs.

### Secrets in git

- **gitleaks** runs in CI on every PR (ADR-009).
- **GitHub push protection** blocks pushes that contain known secret formats.

## Not adopted

- **Relying on `ufw` alone.** Docker bypasses it for published ports.
- **One flat network for everything.** A compromised gateway could then reach the databases directly.
- **Floating tags (`latest`, `postgres:18`).** Images would change without a PR or a review.

## Consequences

- From the internet, only ports 22, 80 and 443 answer. We can show this with `nmap`.
- Databases cannot be reached from outside, or even from the gateway.
- Some third-party images cannot follow every rule. Their exceptions are written down, so `docker inspect` matches what we claim.
- Dependabot PRs need regular review, or they pile up.
