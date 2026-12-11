# Security

This document describes the repository security controls for Travel Plan.
The decisions are defined in [ADR-017](adr/017-hardening-and-patching.md).

## Dependency updates

Dependabot checks dependencies weekly and opens pull requests for updates.

The configuration is stored in `.github/dependabot.yml`.

| Ecosystem | Scope |
|---|---|
| Maven | `backend/*` |
| Docker Compose | Root Compose files |
| Docker | `backend`, `frontend` (web image, TP-25), `infra/ansible/image` |
| pip | `infra/ansible/image` |

Minor and patch updates are grouped by ecosystem. Dependabot pull requests
use the `chore(deps)` commit-message prefix and must pass normal CI checks
and code review before merging.

## Authentication

Login, tokens, roles and their known limits: [auth.md](auth.md) (ADR-013).

## Secret protection

- Gitleaks scans pull requests in CI, as defined by ADR-009.
- GitHub Secret Scanning is enabled for the repository.
- GitHub Push Protection is enabled for the repository.
- Push Protection blocks pushes that contain detected secrets.

Never commit credentials, tokens, private keys, or other secrets.
Use the approved secret-management process described in
[ADR-016](adr/016-tls-and-secrets.md).

## Server and container updates

Ubuntu security updates are installed daily through `unattended-upgrades`,
as described in ADR-017.

Docker image dependency updates are proposed by Dependabot through pull
requests and must pass CI and review before merging.

Docker Engine upgrades are performed manually in a planned maintenance
window. Automatic updates must not unexpectedly restart running containers.

Container hardening and network isolation requirements are documented
in ADR-017 and the relevant operational documentation.
