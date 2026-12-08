# ADR-011: Ansible

- **Status:** Accepted (amended 2026-12-07 in TP-23: how Ansible connects, what `common` and `docker` do)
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
| `caddy` | Reverse proxy and TLS |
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
