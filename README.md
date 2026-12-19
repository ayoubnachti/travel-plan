# Travel-Plan

Infrastructure and admin dashboard for a Travel Management System: Spring Boot microservices behind an API gateway, an Angular admin UI, PostgreSQL and Neo4j, deployed with Jenkins, SonarQube, Ansible, Vault and Let's Encrypt.


## Planned layout

| Path | Contents |
|---|---|
| `backend/<service>` | One Maven project per microservice: `gateway`, `discovery`, `user`, `travel`, `booking`, `payment` |
| `backend/Dockerfile` | Shared image recipe for all Spring services (Temurin 25 JRE, non-root uid 10001, layered jar) |
| `compose.yaml` / `compose.dev.yaml` | Base stack (no published ports) / local development overrides (loopback ports) |
| `neo4j/` | Neo4j constraints and indexes (`constraints.cypher`) |
| `rabbitmq/` | RabbitMQ config overrides |
| `tempo/`, `grafana/` | Tempo config (traces, 7 days) and Grafana provisioning (Tempo datasource only) |
| `vault/` | Vault policies, one per service |
| `frontend/` | Angular admin dashboard |
| `infra/` | Ansible roles and playbooks |
| `docs/` | Architecture, ADRs (`docs/adr/`), runbooks |
| `scripts/` | Developer and ops scripts |

Frontend setup and commands: [Frontend README](frontend/README.md).

## Getting started

### Prerequisites
- Docker Desktop (Windows/macOS) or Docker Engine (Linux), with Compose v2.
- bash (Git Bash on Windows).
- openssl (ships with Git Bash, macOS and Linux).
- JDK 25 only if you build or test a service outside Docker (`./mvnw` in `backend/<service>`).

### Start
```bash
./scripts/dev-up.sh
```
The script checks the prerequisites, creates `.env` from `.env.example` if it is missing,
starts and seeds the dev Vault, starts PostgreSQL, Neo4j and RabbitMQ and provisions them
(one database and one user per service, Neo4j constraints, RabbitMQ vhost and users),
then builds and starts the stack. It is safe to re-run.
The first run on a clean machine takes a few minutes (image pulls, Maven downloads).
With images already built, it takes about 2–3 minutes.

| What | URL |
|---|---|
| Gateway (all API traffic) | http://127.0.0.1:8080/api/... |
| Routing check (ADMIN token) | http://127.0.0.1:8080/api/{users,travels,bookings,payment-methods}/ping |
| Eureka dashboard | http://127.0.0.1:8761 |
| Vault (dev) | http://127.0.0.1:8200 |
| PostgreSQL | `127.0.0.1:5432`, `<service>_db` / `<service>_svc` |
| Neo4j Browser | http://127.0.0.1:7474, connect to `bolt://127.0.0.1:7687` |
| RabbitMQ UI | http://127.0.0.1:15672, user `admin` |
| Grafana (traces) | http://127.0.0.1:3000, user `admin` |

All ports listen on loopback only. Passwords: `.env` (admin users) and the dev Vault
(service users). Details: [docs/ops/data-stores.md](docs/ops/data-stores.md).
Schemas: [docs/schema.md](docs/schema.md).
Traces: every service sends its spans to Tempo, which has no port (query it from a container on the
`obs` network), and Grafana shows them. How to follow one request across the services and RabbitMQ:
[docs/observability.md](docs/observability.md).

### Smoke test
Wait about 60–90 s after the services report healthy (Eureka refresh cycles), then log in as the
seeded ADMIN ("Log in" below) and call a ping route with the token (every API needs ADMIN):
```bash
curl -s http://127.0.0.1:8080/api/users/ping -H 'Authorization: Bearer <accessToken>'
# {"instance":"user:<uuid>","service":"user"}
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/api/travels/ping   # no token
# 401
```
Run the first one again: the answer alternates between the 2 user replicas.

`.env` and `.env.vault` hold fake dev values only and are git-ignored.
Dev Vault details: [docs/ops/dev-vault.md](docs/ops/dev-vault.md).

### Log in

A seeded ADMIN account exists on a fresh start (ADR-013). Username `admin`; the password comes
from Vault `secret/user/admin`:

- **Dev:** `USER_ADMIN_PASSWORD` in `.env` (dev-up puts it into the dev Vault).
- **Server:** generated on the server and never written to the repo. Read it with the root token
  (steps in [docs/ops/vault-server.md](docs/ops/vault-server.md), "Admin commands by hand"):
  ```bash
  ssh ubuntu@oci-demo
  docker exec -it travel-plan-vault sh
  read -rs VAULT_TOKEN && export VAULT_TOKEN   # paste the root token (hidden), inside the container
  vault kv get -field=password secret/user/admin
  ```

```bash
curl -s http://127.0.0.1:8080/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"<password>"}'
# {"accessToken":"eyJ...","tokenType":"Bearer","expiresIn":900}   + refresh cookie
curl -s http://127.0.0.1:8080/api/users/me -H 'Authorization: Bearer <accessToken>'
# {"id":"...","username":"admin","role":"ADMIN"}
```

Endpoints, tokens, cookie and known limits: [docs/auth.md](docs/auth.md). Users CRUD:
[docs/users-api.md](docs/users-api.md). Travelers per travel (bookings, capacity, `travel.deleted`):
[docs/booking-api.md](docs/booking-api.md). How `travel` publishes `travel.deleted` (outbox, relay, contract):
[docs/travel-events.md](docs/travel-events.md). How `user` publishes `user.deleted` and booking frees the
places: [docs/user-events.md](docs/user-events.md). Payment methods CRUD (Stripe marked unavailable, 409 on
delete when in use): [docs/payment-api.md](docs/payment-api.md).

### Stop
```bash
docker compose -f compose.yaml -f compose.dev.yaml down
```
The dev Vault is in-memory, so stopping it wipes it. `dev-up.sh` seeds it again on every run.
PostgreSQL, Neo4j and RabbitMQ keep their data in Docker volumes. To start from empty
volumes, add `-v` to the command above.

### Tests
```bash
cd backend/<service> && ./mvnw test
```
Tests never register with or fetch from Eureka, so no running stack is needed.

### Java formatting
Before pushing Java changes, run `./mvnw spotless:apply` from each changed
`backend/<service>` directory. CI runs `spotless:check` during `mvn verify`
and fails if formatting is incorrect.

Known log warnings and why they're accepted: [docs/ops/known-warnings.md](docs/ops/known-warnings.md).

### Server setup (Ansible)
```bash
scripts/ansible.sh ansible-playbook site.yml --check --diff   # dry run
scripts/ansible.sh ansible-playbook site.yml --diff           # real run
```
Ansible runs in a pinned container, so it works from Windows too. Needs Docker and access to
the server's Tailscale network. How it works, how to run it and how to explain it:
[docs/ops/ansible.md](docs/ops/ansible.md).
Caddy, the HTTPS entry point (shared with other apps on the server; we own only our site file):
[docs/ops/caddy.md](docs/ops/caddy.md).
Deploy the app on the server (`deploy.yml`, live at https://travel.ayoubnachti.dev):
[docs/ops/deploy.md](docs/ops/deploy.md).

### Failover test (load + kill a replica)
```bash
scripts/failover-test.sh dev-kill-user "docker kill travel-plan-user-1"   # then: dc start user
```
k6 in a container, 60 s of load, kills the replica after 15 s, fails if any request failed.
Results in `loadtest/results/` (not committed). How failover works and the measured numbers:
[docs/ops/failover.md](docs/ops/failover.md).

## Contributing

- All work is tracked as issues `TP-<n>` (issue `#n` = `TP-n`).
- Branch per ticket from an up-to-date `main`: `feat/TP-<n>-<desc>` (also `fix/`, `docs/`, `chore/`, `test/`).
- PR titles follow `type(scope): TP-<n> description`. PRs need one approval and all conversations resolved; nobody pushes to `main` directly.

## Team

- Youssef Jaouhar ([@Jaouhar-Yossef](https://github.com/Jaouhar-Yossef))
- Ayoub Nachti ([@ayoubnachti](https://github.com/ayoubnachti))
