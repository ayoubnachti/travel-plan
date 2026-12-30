# Security

This document is the map of Travel Plan's security controls: what each one is and where it is
explained. The decisions are in [ADR-016](adr/016-tls-and-secrets.md) (TLS and secrets),
[ADR-017](adr/017-hardening-and-patching.md) (hardening and patching) and
[ADR-013](adr/013-authentication-and-authorization.md) (authentication).

## Explain it in the audit

1. **How is TLS done?** Caddy is the only public entry point, on ports 80 and 443. It gets its
   certificate from Let's Encrypt only (the issuer is pinned), redirects HTTP to HTTPS and sends
   HSTS ([ops/caddy.md](ops/caddy.md)). Vault listens with TLS, using a self-signed certificate
   made by Ansible. Traffic between services is not encrypted: it stays on internal Docker
   networks that can't be reached from outside. We say this openly (ADR-016).
2. **Where are the secrets?** In Vault, in server mode, on the server. Each service logs in with
   its own AppRole and can only read `secret/<service>/*`
   ([ops/vault-server.md](ops/vault-server.md)). Nothing real is in the repo: `.env` is
   git-ignored, dev uses fake values, and Gitleaks and GitHub push protection block leaks.
3. **Where is least privilege applied?** Each service has its own database user, which can only
   open its own database. The gateway is not on the `data` network, so it can't reach a data
   store. Containers run as non-root, with no Linux capabilities and a read-only file system.
   Jenkins has no Vault access. Its SonarQube token can only browse and analyse the
   `travel-plan-*` projects. Youssef has no server account. Details in the table below.
4. **Who can reach the server?** People: only through Tailscale SSH, from Ayoub's devices. sshd
   accepts only the `deploy` user, with a key. Port 22 does not answer from the internet (checked
   2026-12-07). `deploy` is as powerful as root, and we say so ([ops/ansible.md](ops/ansible.md)).
5. **Who can call which API?** Only sign-up, login, refresh and logout are open. The gateway and
   every service check the JWT (RS256), and the service checks the role. A route is `ADMIN` only
   unless it was opened on purpose. No token gives 401, a role that is not allowed gives 403, both
   as ProblemDetail ([auth.md](auth.md)). The full list: [contracts.md](contracts.md#9-who-can-call-what).
   In phase 1 (tag `travel-plan-v1.0`) every API is admin-only.
6. **How are vulnerabilities handled?** Dependabot opens update PRs every week. Every PR runs the
   SonarQube analysis and fails if the quality gate is not OK (ADR-009). The gate's conditions are
   set in SonarQube, not in the repo: not verified here. Ubuntu security updates install every day.
7. **Where do card data and the PayPal keys go?** Card numbers never reach our code, our API or
   our logs: the card fields are PayPal's own frames, served by `sandbox.paypal.com`, and the
   browser sends them to PayPal. The PayPal app's secret is in Vault (`secret/payment/paypal`),
   read only with the `payment` AppRole; the client id is public, the browser needs it. The secret
   and PayPal's access token are never logged, and PayPal never receives our JWT. The amount comes
   from `travel`, never from the browser ([payment-api.md](payment-api.md), ADR-022 amendment).
8. **Which service calls the internet?** Only `payment`, to PayPal's REST API over HTTPS. The `app`
   network is not `internal`, so nothing stops another service from doing it too (Known limits).
9. **What is not protected?** See "Known limits" at the end. The main ones: no TLS between
   services, no login rate limit, the deploy key is root on the server, and the external port scan
   (#37) is not done yet.

## Controls

| Area | Control | Details |
|---|---|---|
| TLS, public | Caddy, Let's Encrypt issuer pinned, HTTP → HTTPS, HSTS | [ops/caddy.md](ops/caddy.md), ADR-016 |
| TLS, Vault | Self-signed certificate made by Ansible, trusted by the services | [ops/vault-server.md](ops/vault-server.md) |
| Secrets | Vault KV v2, one AppRole and one policy per service (`vault/policies/`), what is stored | [ops/vault-server.md](ops/vault-server.md), [ops/dev-vault.md](ops/dev-vault.md), ADR-016 amendment |
| Secrets, deploy | Each service's Vault login in a root-only file on the server; Jenkins holds no Vault token | [ops/deploy.md](ops/deploy.md) |
| Login and roles | JWT RS256, 15 min access token, rotating refresh cookie. Token checked at the gateway and in every service, role checked in every service | [auth.md](auth.md), ADR-013 |
| Networks | `edge`, `app`, `data` (internal), `obs`; only Caddy publishes ports | ADR-017 amendment |
| Containers | Non-root, `cap_drop: ALL`, `no-new-privileges`, read-only file system, memory limit | ADR-017, ADR-021 |
| Data stores | One database user per service, `CONNECT` removed from `PUBLIC`, admin passwords in Vault, exceptions listed | [ops/data-stores.md](ops/data-stores.md), ADR-007 |
| Server access | Tailscale SSH for people, sshd for `deploy` only, pinned host key | [ops/ansible.md](ops/ansible.md), ADR-017 |
| CI access | Jenkins matrix (Ayoub admin, Youssef run and read), SonarQube permission template, `jenkins-ci` token | [ops/ci-server.md](ops/ci-server.md), ADR-010 |
| Git | Ruleset on `main`: PR, 1 approval, required Jenkins check | ADR-018 amendment |
| Payments | Card fields served by PayPal (we never see card data); PayPal secret in Vault for the `payment` AppRole only, never logged; the amount read from `travel`; PayPal gets its own credentials, never our JWT | [payment-api.md](payment-api.md), ADR-022 amendment |
| Traces (Tempo, Grafana) | On `obs` only, no published port. Grafana reached by SSH tunnel, anonymous access and sign-up off, admin password in Vault (`secret/infra/grafana`). Tempo has no port, even in dev | [observability.md](observability.md), ADR-023, ADR-017 and ADR-016 amendments |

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

## Known limits

Each one is explained in the linked doc.

| Limit | Where |
|---|---|
| No TLS between services (internal Docker networks only) | ADR-016 |
| No login rate limit or lockout (#14 cut) | [auth.md](auth.md) |
| An access token stays valid up to 15 min after logout | [auth.md](auth.md) |
| `deploy` is root-equivalent; its key is a Jenkins credential, and a collaborator could read it through a PR's `Jenkinsfile` | [ops/deploy.md](ops/deploy.md), ADR-017 |
| The Jenkins agent has the Docker socket, so it is root-equivalent on the host | [ops/deploy.md](ops/deploy.md) |
| A service's Vault secret_id is visible in `docker inspect` and never expires | [ops/deploy.md](ops/deploy.md) |
| Vault: manual unseal, self-signed certificate with no rotation, all key parts held by one person, no audit log, no backup | [ops/vault-server.md](ops/vault-server.md) |
| Neo4j Community has no roles: one password for everything | [ops/data-stores.md](ops/data-stores.md) |
| The admin role can bypass the `main` ruleset in a PR | ADR-018 amendment |
| External port scan with `nmap` and the OCI security list check not done yet (#37) | ADR-017 |
| The `obs` network is not `internal`: Tempo and Grafana could reach the internet | [observability.md](observability.md), ADR-017 amendment |
| The `app` network is not `internal` either: `payment` needs it to reach PayPal, and every other service could reach the internet too | ADR-017 amendment, [architecture.md](architecture.md) |
| The 3-D Secure result is checked in the browser only, not again by our API | [payment-api.md](payment-api.md), ADR-022 amendment |
| No Content Security Policy yet: a strict one (L12) must allow PayPal's domains | [payment-api.md](payment-api.md) |
