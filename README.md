# Travel-Plan

Infrastructure and admin dashboard for a Travel Management System: Spring Boot microservices behind an API gateway, an Angular admin UI, PostgreSQL and Neo4j, deployed with Jenkins, SonarQube, Ansible, Vault and Let's Encrypt.


## Planned layout

| Path | Contents |
|---|---|
| `backend/<service>` | One Maven project per microservice: `gateway`, `discovery`, `user`, `travel`, `booking`, `payment` |
| `backend/Dockerfile` | Shared image recipe for all Spring services (Temurin 25 JRE, non-root uid 10001, layered jar) |
| `compose.yaml` / `compose.dev.yaml` | Base stack (no published ports) / local development overrides (loopback ports) |
| `frontend/` | Angular admin dashboard |
| `infra/` | Ansible roles and playbooks |
| `docs/` | Architecture, ADRs (`docs/adr/`), runbooks |
| `scripts/` | Developer and ops scripts |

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
starts and seeds the dev Vault, then builds and starts the stack. It is safe to re-run.
The first run on a clean machine takes a few minutes (Maven downloads). Later runs are
faster thanks to the build cache.

| What | URL |
|---|---|
| Gateway (all API traffic) | http://localhost:8080 |
| Eureka dashboard | http://localhost:8761 |
| Routing check (temporary) | http://localhost:8080/api/{users,travels,bookings,payment-methods}/ping |
| Gateway (all API traffic) | http://127.0.0.1:8080/api/... |
| Eureka dashboard | http://127.0.0.1:8761 |
| Vault (dev) | http://127.0.0.1:8200 |

All ports listen on loopback only.

### Smoke test
Wait about 60–90 s after the services report healthy (Eureka refresh cycles), then:
```bash
curl http://127.0.0.1:8080/api/users/ping
# {"instance":"user:<uuid>","service":"user"}
```
Run it again: the answer alternates between the 2 user replicas.

`.env` and `.env.vault` hold fake dev values only and are git-ignored.
Dev Vault details: [docs/ops/dev-vault.md](docs/ops/dev-vault.md).

### Stop
```bash
docker compose -f compose.yaml -f compose.dev.yaml down
```
The dev Vault is in-memory, so stopping it wipes it. `dev-up.sh` seeds it again on every run.

### Tests
```bash
cd backend/<service> && ./mvnw test
```
Tests never register with or fetch from Eureka, so no running stack is needed.

Known log warnings and why they're accepted: [docs/ops/known-warnings.md](docs/ops/known-warnings.md).

## Contributing

- All work is tracked as issues `TP-<n>` (issue `#n` = `TP-n`).
- Branch per ticket from an up-to-date `main`: `feat/TP-<n>-<desc>` (also `fix/`, `docs/`, `chore/`, `test/`).
- PR titles follow `type(scope): TP-<n> description`. PRs need one approval and all conversations resolved; nobody pushes to `main` directly.

## Team

- Ayoub Nachti ([@ayoubnachti](https://github.com/ayoubnachti))
- Youssef
