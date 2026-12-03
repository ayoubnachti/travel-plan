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
- Docker with Compose v2 (Docker Desktop on Windows/macOS).
- JDK 25 only if you build or test a service outside Docker (`./mvnw` in `backend/<service>`).

### Start
```bash
docker compose -f compose.yaml -f compose.dev.yaml up -d --build --wait
```
TP-6 wraps this (plus the dev Vault) into `scripts/dev-up.sh`.

| What | URL |
|---|---|
| Gateway (all API traffic) | http://localhost:8080 |
| Eureka dashboard | http://localhost:8761 |
| Routing check (temporary) | http://localhost:8080/api/{users,travels,bookings,payment-methods}/ping |

Allow about 60–90 s after `--wait` returns before the first routed call succeeds:
registration, the Eureka server cache and the gateway's registry fetch each refresh
every 30 s by default (tuned in the load-balancing/failover ticket).

### Stop
```bash
docker compose -f compose.yaml -f compose.dev.yaml down
```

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