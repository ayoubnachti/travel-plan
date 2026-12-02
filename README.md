# Travel-Plan

Infrastructure and admin dashboard for a Travel Management System: Spring Boot microservices behind an API gateway, an Angular admin UI, PostgreSQL and Neo4j, deployed with Jenkins, SonarQube, Ansible, Vault and Let's Encrypt.


## Planned layout

| Path | Contents |
|---|---|
| `backend/<service>` | One Maven project per microservice: `gateway`, `discovery`, `user`, `travel`, `booking`, `payment` |
| `frontend/` | Angular admin dashboard |
| `infra/` | Docker Compose, Ansible roles and playbooks |
| `docs/` | Architecture, ADRs (`docs/adr/`), runbooks |
| `scripts/` | Developer and ops scripts |

## Getting started

A single command to start the full stack from a fresh clone is coming in TP-6.

## Contributing

- All work is tracked as issues `TP-<n>` (issue `#n` = `TP-n`).
- Branch per ticket from an up-to-date `main`: `feat/TP-<n>-<desc>` (also `fix/`, `docs/`, `chore/`, `test/`).
- PR titles follow `type(scope): TP-<n> description`. PRs need one approval and all conversations resolved; nobody pushes to `main` directly.

## Team

- Ayoub Nachti ([@ayoubnachti](https://github.com/ayoubnachti))
- Youssef
