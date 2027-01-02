# ADR-011: Ansible

- **Status:** Accepted (amended 2026-12-07 in TP-23: how Ansible connects, what `common` and `docker` do; amended 2026-12-09 in TP-26: scope of `caddy`; amended 2026-12-18 in TP-38: roles and deploys as built, see the end; amended 2026-12-19 in TP-38: Tempo and Grafana in the `app` role; amended 2027-01-02 in TP-109: deploy outage)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for Ansible playbooks to deploy the system. The audit checks that:

- the playbooks run without errors;
- running them again does not break anything;
- we can explain one playbook in detail.

We work on Windows. Ansible does not run on Windows as a control node.

## Decision

**Who runs Ansible:**

- Jenkins runs it on `main` to deploy (ADR-009).
- We run it by hand from a pinned Ansible container (`scripts/ansible.sh`, ansible-core 2.22.1, ADR-006). Everyone gets the same version, on any OS.

**How it connects:** always as the `deploy` user, never as the server's admin account (`ubuntu`).

- **From a laptop:** through Tailscale SSH. Tailscale checks who you are, so no SSH key is needed on the laptop. Port 22 is closed to the internet.
- **From Jenkins (TP-25):** Jenkins runs on the server, outside Tailscale. It uses the normal SSH server with the `deploy` key. The private key lives only in Jenkins credentials.
- **The very first run** logs in as `ubuntu`, because `deploy` doesn't exist yet. It creates `deploy`. After that, only `deploy` is used.

**Server identity:** the server's public host key is pinned in the repo (`inventories/prod/known_hosts`). Ansible refuses any other key.

**Roles:**

| Role | What it does |
|---|---|
| `common` | `deploy` user, SSH hardening, automatic security updates (TP-23) |
| `docker` | Checks Docker and keeps it running. Never installs, upgrades or restarts it, because that would restart every container (TP-23) |
| `caddy` | Our site file for the shared Caddy: Let's Encrypt issuer, HTTPS headers, gateway upstreams. Validates, then reloads Caddy without a restart (TP-26) |
| `vault` | Vault server and its config |
| `app` | Our services, with their Compose files and replica counts |
| `ci` | Jenkins and SonarQube config (ADR-010) |
| `observability` | Logs, traces, metrics, dashboards (ADR-012) |
| `backups` | Nightly PostgreSQL dump (ADR-007) |

**Playbooks:**

- `site.yml` sets up the whole server and deploys everything.
- `deploy.yml` deploys the services. This is the one we explain in the audit.

**Idempotent.** A second run with no changes must show `changed=0`. Changing one variable (for example a replica count) must change only that one thing.

**Deploying a service recreates both of its replicas together.** That service is down for a short time. The others keep running.

## Not adopted

- **Ansible installed on our laptops.** It does not run on Windows, and versions would drift between us.
- **SSH as the admin user.** More rights than a deploy needs.
- **An SSH key on each laptop.** Tailscale SSH already proves who you are. One fewer key to lose.
- **Rolling updates (one replica at a time).** More work. It stays a possible bonus if we have time.

## Consequences

- Anyone can run the playbooks with one command and get the same result.
- A deploy causes a short downtime for the service being deployed.
- The playbooks must be written so a re-run changes nothing. We test this before the audit. First proof: TP-23, `changed=0` on the second run (`docs/ops/ansible.md`).
- Every few hours, a laptop run needs a fresh Tailscale check: `ssh deploy@oci-demo true` first.
- How to run it and how to explain it: `docs/ops/ansible.md`.

**Amended in TP-26 (2026-12-09): Caddy is shared host infrastructure.** The Caddy container on the server also serves buy-01, Jenkins and SonarQube, and is run by a separate Compose project (`/home/ubuntu/infra`). Travel-Plan's `caddy` role does not manage the container, its image, its certificates or the main Caddyfile. It writes only our site file, imported by the main Caddyfile, and reloads Caddy. A Travel-Plan run can't restart Caddy or change another site. The one-time host steps (import line, edge network, image pin) are manual and written down in `docs/ops/caddy.md`.

## Amendment (TP-38, 2026-12-18): what was built

- **Roles:** `common`, `docker`, `vault`, `caddy`, `app` and `ci` (`infra/ansible/roles/`). There is no `backups` role: the nightly dump (#30) was cut (ADR-007 amendment). There is no `observability` role (2026-12-19 amendment below).
- **Who runs what:** Jenkins runs only `deploy.yml` (the `app` role), through `scripts/ci-deploy.sh`. `site.yml` and the `ci` role (`--tags ci`) are run by hand from a laptop. Jenkins never runs the `ci` role (`docs/ops/ansible.md`).
- **A deploy recreates every Spring container at once**, not only the changed service. Measured on the server: about 40 s of errors (`docs/ops/failover.md`, "Known limits"). This replaces "a short downtime for the service being deployed".
- **Idempotence:** proven by hand, `changed=0` on the second run (`docs/ops/ansible.md`, "Proof"). A CI check of this is part of #37, still open.

## Amendment (TP-38, 2026-12-19): Tempo and Grafana in the `app` role

- **No `observability` role.** #32 (merged in #95) put Tempo and Grafana in the `app` role: the same
  Compose project (`travel-plan`) and template as the services
  (`infra/ansible/roles/app/templates/compose.yaml.j2`).
- **Same secret-file pattern as the data stores.** The vault role creates `secret/infra/grafana`. The
  `app` role writes it to `/opt/travel-plan/app/secrets/grafana_admin_password` (`0400`, Grafana's
  uid 472), only in a run with the root token ([docs/ops/deploy.md](../ops/deploy.md)).
- **A separate role** makes sense only if phase 2 brings back Loki, Alloy or Prometheus.

Decision: [ADR-023](023-observability.md). How it works: [docs/observability.md](../observability.md).

## Amendment (TP-109, 2027-01-02): the deploy outage is now about 2 minutes

The "about 40 s of errors" above was measured on 2026-12-14, before phase 2. With 14 Spring
containers at 512M, recreating them all under load gave **2 min 12 s of errors** (9 × 502 and
1,050 × 503 from Caddy, no 504). Likely cause, not proven: 14 Java services start together on 4
shared CPUs. Don't merge to `main` shortly before or during a demo: every merge deploys. Details:
[docs/ops/failover.md](../ops/failover.md), "k6 runs on the server, phase 2".
