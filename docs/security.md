# Security

This document describes the repository security controls for Travel Plan.
The decisions are defined in [ADR-017](adr/017-hardening-and-patching.md).

## Dependency updates

Dependabot checks dependencies weekly and opens pull requests for updates.

The configuration is stored in `.github/dependabot.yml`.

| Ecosystem | Scope |
|---|---|
| Maven | `backend/booking`, `backend/discovery`, `backend/gateway`, `backend/payment`, `backend/travel`, `backend/user` |
| npm | `frontend` |
| Docker | Root Compose files, `backend`, `infra/ansible/image`, `infra/ci/sonarqube` |

Minor and patch updates are grouped by ecosystem. Dependabot pull requests
must go through the normal CI checks and code review before merging.

The npm configuration is intended for the Angular application introduced
in TP-12. It becomes effective once `frontend/package.json` exists.

## Secret protection

- Gitleaks scans pull requests in CI, as defined by ADR-009.
- GitHub Secret Scanning and Push Protection should be enabled in the
  repository security settings.
- Push Protection blocks pushes that contain detected secrets.
- Repository security settings are managed by the repository owner.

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
