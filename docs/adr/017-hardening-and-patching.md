# ADR-017: Hardening and patching

- **Status:** Accepted (amended 2026-12-06 in TP-27: RabbitMQ on `data`, `obs` members, dev-only `devhost`; amended 2026-12-07 in TP-23: server access, `deploy` user, port 22 closed, tunnel checked; amended 2026-12-18 in TP-38: networks as built, see the end; amended 2026-12-19 in TP-38: Tempo and Grafana on `obs`)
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

On the server, admin UIs are reached through an SSH tunnel to the container. **Checked on the server in TP-23:** the server itself can reach a container on an internal network (it has an address on that network's bridge). Docker's `DOCKER-INTERNAL` rules only block traffic that comes from another network or goes out to one. A tunnel from a laptop to the container worked. How to: `docs/ops/data-stores.md`.

**Only Caddy publishes ports** (80 and 443). Docker skips the `ufw` firewall for published ports, so the safe rule is to publish nothing else. From the internet, port 22 does not answer (checked 2026-12-07): people reach the server only through Tailscale. TP-37 confirms the open ports with `nmap` and the OCI security list.

### Server access

**People log in through Tailscale SSH only.** The Tailscale policy for the server:

- only Ayoub's own devices (`autogroup:self`);
- only non-root users (`autogroup:nonroot`; `root` removed in TP-23);
- "check" mode: Tailscale asks you to sign in again in a browser every 12 hours.

Youssef has no account on the server (ADR-010). His work goes through GitHub, Jenkins and SonarQube.

**The normal SSH server (sshd) is only for `deploy`.** Jenkins uses it to deploy (`docs/ops/deploy.md`). Our settings are in `/etc/ssh/sshd_config.d/10-travel-plan.conf`. sshd keeps the first value it reads, and this file is read first, so it wins:

- `AllowUsers deploy`: nobody else, not even `ubuntu`;
- `PermitRootLogin no`;
- keys only: no passwords, no keyboard-interactive;
- `MaxAuthTries 3`.

**The `deploy` user:** one SSH key, a locked password, and sudo without a password. It is **not** in the `docker` group.

- Ansible needs full sudo. It runs its own generated code through `sudo`, so a sudo rule limited to a few commands doesn't work with it.
- The `docker` group gives root power too. With sudo already there, it adds nothing.
- So `deploy` is as powerful as root. We say so openly. We protect who can become `deploy`: one key, kept only in Jenkins, and an sshd that the internet can't reach.

The `ubuntu` admin account keeps its sudo. It logs in through Tailscale only. An old key (`audit-key`) was removed from it in TP-23.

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
- **unattended-upgrades** installs Ubuntu security updates on the server every day. It only takes updates from Ubuntu's own archives. Docker comes from Docker's own archive, so it is never upgraded by itself, and the containers are never restarted by an update. Automatic reboot is off (written down in `/etc/apt/apt.conf.d/52travel-plan-unattended-upgrades`). `needrestart` is not installed, so updates don't restart services either. Docker upgrades are done by hand, in a planned window.
- All versions are pinned (ADR-006), so updates only come through these PRs.

### Secrets in git

- **gitleaks** runs in CI on every PR (ADR-009).
- **GitHub push protection** blocks pushes that contain known secret formats.

## Not adopted

- **Relying on `ufw` alone.** Docker bypasses it for published ports.
- **One flat network for everything.** A compromised gateway could then reach the databases directly.
- **Floating tags (`latest`, `postgres:18`).** Images would change without a PR or a review.
- **A limited sudo rule for `deploy`.** Ansible can't work with it (see Server access).
- **`deploy` in the `docker` group.** Root power without sudo's log, and nothing gained.
- **`ubuntu` allowed in sshd as a spare way in.** The port is closed to the internet anyway. One less way in to protect.

## Consequences

- From the internet, only ports 80 and 443 answer. We can show this with `nmap` (TP-37).
- If Tailscale stops working on the server, nobody can SSH in. The way back is the OCI Console (not tested yet).
- The `deploy` key is as powerful as root. It is the Jenkins credential `travel-plan-deploy-ssh`. Since TP-29 it is set by JCasC in the global store; only the Travel-Plan job runs on this Jenkins (ADR-010).
- Databases cannot be reached from outside, or even from the gateway.
- Some third-party images cannot follow every rule. Their exceptions are written down, so `docker inspect` matches what we claim.
- Dependabot PRs need regular review, or they pile up.

## Amendment (TP-38, 2026-12-18): networks as built

The network table above is replaced by this one. Sources: `compose.yaml` and `infra/ansible/roles/app/templates/compose.yaml.j2`.

| Network | Who is on it |
|---|---|
| `edge` | Caddy, gateway, `web` (the admin dashboard, ADR-019) |
| `app` | gateway, services, Eureka |
| `data` (internal, no internet) | services, PostgreSQL, Neo4j, RabbitMQ, Vault |
| `obs` | Tempo, Grafana, services, gateway, Eureka (2026-12-19 amendment below) |

Alloy, Loki and Prometheus were cut (#33). "Third-party containers (… monitoring)" above now means Tempo and Grafana (2026-12-19 amendment below).

The `nmap` check of open ports (TP-37, #37) is still open. The claim "only ports 80 and 443 answer" rests on the 2026-12-07 check of port 22 and on "only Caddy publishes ports".

## Amendment (TP-38, 2026-12-19): Tempo and Grafana on `obs`

#32 (merged in #95) added Tempo and Grafana. Decision: [ADR-023](023-observability.md).

- **Grafana is on `obs` only, not on `edge`.** The first network table put it on `edge` for a public
  subdomain, which was cut. It publishes no port and is reached by an SSH tunnel
  ([docs/observability.md](../observability.md)).
- **`obs` is now:** Tempo, Grafana, services, gateway, Eureka.
- **Hardening:** Tempo and Grafana run with a read-only root filesystem, `cap_drop: ALL`,
  `no-new-privileges` and a memory limit. Grafana runs as uid 472.
- **Known limit: `obs` is not `internal`.** Tempo and Grafana could reach the internet (Grafana's
  usage reporting and update checks are off). The TP-23 check above proved a tunnel to a test
  container on an internal network, but a tunnel to Grafana on an internal `obs` is not verified, so
  `obs` stays a normal network for now.
