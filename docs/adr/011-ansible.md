# ADR-011: Ansible

- **Status:** Accepted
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

**How it connects:** over SSH as a `deploy` user, with its own key. It does not use the server's admin account.

**Roles:**

| Role | What it does |
|---|---|
| `common` | Base packages, users, automatic security updates |
| `docker` | Docker and Compose |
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
- **Rolling updates (one replica at a time).** More work. It stays a possible bonus if we have time.

## Consequences

- Anyone can run the playbooks with one command and get the same result.
- A deploy causes a short downtime for the service being deployed.
- The playbooks must be written so a re-run changes nothing. We test this before the audit.
