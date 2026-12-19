# ADR-016: TLS and secrets

- **Status:** Accepted (amended 2026-12-08 in TP-24: Vault setup; amended 2026-12-10 in TP-25: how services get their login; deploy user has no Vault access; amended 2026-12-18 in TP-38: what is stored, see the end; amended 2026-12-19 in TP-38: Grafana password)
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks for:

- TLS for all communications, with Let's Encrypt certificates;
- a secret manager such as HashiCorp Vault for API keys and passwords;
- least privilege everywhere.

No secret may be in the repo. A fresh clone must still start with one command.

## Decision

### TLS

**Public traffic.** Caddy is the only entry point (ports 80 and 443). It gets certificates from Let's Encrypt. We pin Let's Encrypt as the issuer, so Caddy cannot fall back to another one. HTTP redirects to HTTPS. HSTS tells browsers to always use HTTPS.

**Vault.** Vault listens with TLS. Its certificate comes from our own small internal CA, created by Ansible.

**Traffic between services** stays on internal Docker networks that are not reachable from outside (ADR-017). It does not use TLS. We say this openly.

### Secrets

**Vault runs in server mode** on the server.

- It is sealed after every restart. We unseal it by hand.
- The unseal key is split into 5 parts. Any 3 open Vault. The parts are kept offline, never on the server or in the repo.

**One AppRole per service.** Each service logs in to Vault with its own role. It can only read its own secrets. It gets 403 on another service's path.

**What is stored:** database passwords, API keys (Stripe, PayPal), the private key that signs the JWTs (ADR-013), the Grafana admin password. They are static secrets in the KV v2 engine.

**The deploy user** can create the login ids that services need. It cannot read the services' secrets. (Replaced in TP-25, see below: the deploy user has no Vault access.)

**Amended in TP-24 (2026-12-08), simpler for the deadline:** `file` storage on a Docker volume; one self-signed certificate made by Ansible instead of an internal CA, no rotation; the key is split into **3 parts, any 2** open Vault (not 5/3), all held by Ayoub; the root token is kept offline, not revoked; AppRole lifetimes as in dev. Details and known limits: `docs/ops/vault-server.md`.

**Amended in TP-25 (2026-12-10): how a service gets its Vault login.** Each service container gets its own role_id and secret_id as environment variables, from a root-only file on the server (`/opt/travel-plan/app/vault/<service>.env`). A secret_id is created once and reused, so a deploy doesn't restart every container. The admin passwords of PostgreSQL, Neo4j and RabbitMQ are also in Vault (`secret/infra/*`), and no service can read them. Known limit: the secret_id shows in `docker inspect`, which only root-equivalent users can run.

**Also changed in TP-25: the deploy user gets no Vault access.** The line above ("can create the login ids … cannot read the services' secrets") is not possible with AppRole: whoever can read a role_id and create a secret_id can log in as that service and read its secrets. So only a run with the root token, from the laptop, creates login ids. Jenkins deploys with the login files already on the server and holds no Vault token. Details: `docs/ops/deploy.md`.

**Locally**, `scripts/dev-up.sh` starts Vault in dev mode and fills it with fake values. No real secret is needed to run the project.

**In the repo:** `.env` is git-ignored. `.env.example` has placeholders only.

## Not adopted

- **Auto-unseal with a cloud key service.** More setup and one more cloud dependency. A manual unseal is fine for one server.
- **Dynamic database passwords from Vault.** Safer, but more moving parts. Static secrets with one user per service are enough.
- **TLS between services (mTLS).** Certificates for every service and replica. The internal networks already isolate this traffic.
- **Secrets in `.env` files on the server.** Anyone who can read the file sees every secret.

## Consequences

- After a server restart, services cannot start until someone unseals Vault. This is written in a runbook.
- A leaked service login only exposes that service's secrets.
- Losing 3 of the 5 key parts means losing access to every secret.
- Anyone can clone and run the project with no real secrets.

## Amendment (TP-38, 2026-12-18): what is stored

The line "What is stored" above is replaced by this list. Sources: `scripts/vault-seed-dev.sh` (dev) and `infra/ansible/roles/vault/` (server).

| Path | What | Read by |
|---|---|---|
| `secret/<service>/db` | Database login, for `user`, `travel`, `booking`, `payment` | that service |
| `secret/<service>/rabbitmq` | RabbitMQ login, for `user`, `travel`, `booking` | that service |
| `secret/user/admin` | Seeded ADMIN login (ADR-013) | `user` |
| `secret/user/jwt` | Key pair that signs the JWTs (ADR-013) | `user` |
| `secret/infra/postgres`, `neo4j`, `rabbitmq`, `grafana` | Data store admin logins (server only, TP-25) and the Grafana admin login (TP-32) | no service; root-token runs only |

- **No Stripe or PayPal keys.** The app calls no provider API (ADR-022).
- **Grafana:** see the 2026-12-19 amendment below.
- **Losing key parts:** the consequence "losing 3 of the 5 key parts" is replaced by the TP-24 setup: 3 parts, any 2 open Vault, so losing 2 of the 3 means losing every secret (`docs/ops/vault-server.md`).

## Amendment (TP-38, 2026-12-19): Grafana password

- **The Grafana admin password is in Vault at `secret/infra/grafana`** (server). The vault role
  creates it (`vault_infra_secrets` in `infra/ansible/roles/vault/defaults/main.yml`). Like the other
  `secret/infra/*` passwords, no service policy can read it, and only a root-token run writes it to a
  root-only file on the server. In dev it comes from `.env`.
- **Still no Stripe or PayPal keys** (2026-12-18 amendment, ADR-022).

Decision: [ADR-023](023-observability.md). Access: [docs/observability.md](../observability.md).
