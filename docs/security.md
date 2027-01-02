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

## Prove it in the audit

One block per audit question (TP-110): how we are protected, the tests, and one thing to run or
click. Commands marked *dev* run from the repo root on the dev stack (`./scripts/dev-up.sh`); the
API is at `http://127.0.0.1:8080`.

### SQL injection

- **How:** user input is always a bound parameter, never glued into a query: `JdbcTemplate` with
  `?` (booking), JPQL with `:name` (Spring Data), Cypher with `$param` (catalog, Neo4j), typed
  Elasticsearch queries (catalog search). The only SQL built at run time,
  `FeedbackRepository.FeedbackQuery`, joins constant pieces only. Ids are typed `UUID`, so text in an
  id or a filter is 400 before any query. Checked for TP-110 in every repository of every service:
  nothing to fix.
- **Tests:** `UserPersistenceIntegrationTest` (`user`, real PostgreSQL):
  `sqlInjectionInLoginIsJustAWrongLogin`, `sqlInjectionInATextFieldIsStoredAsPlainText`,
  `sqlInjectionInAFilterIs400AndReturnsNoExtraRows`. `FeedbackReportsDatabaseTest` (`booking`):
  `sqlInjectionInACommentIsStoredAsTextAndTheFilterReturnsNoExtraRows`.
- **Show it (dev):** a classic payload is just a wrong login, 401, no 500:

  ```bash
  curl -s -X POST http://127.0.0.1:8080/api/auth/login -H 'Content-Type: application/json' \
    -d "{\"username\":\"' OR '1'='1\",\"password\":\"' OR '1'='1\"}"
  ```

### XSS

- **How:** Angular escapes every `{{ }}` value, so text from the API is always shown as text. The app
  code has no `innerHTML`, no `bypassSecurityTrust...` and no `DomSanitizer`. No Content Security
  Policy yet (Known limits).
- **Tests:** `travel-card.spec.ts` "TP-110 XSS: shows the title ... as text and creates no element",
  `feedback-pages.spec.ts` "TP-110 XSS: a feedback comment with HTML is shown as text and creates no
  element". Both use `<script>alert(1)</script>` and `<img src=x onerror=alert(1)>`.
- **Show it:** `grep -rnE "innerHTML|bypassSecurityTrust|DomSanitizer" frontend/src/app | grep -v
  spec` prints nothing. Click: as a manager, create a travel titled `<img src=x onerror=alert(1)>`,
  open Browse: the title shows those characters, and no alert opens.

### Hashed passwords

- **How:** BCrypt through Spring's `DelegatingPasswordEncoder`, stored as `{bcrypt}$2a$10$...`. Refresh
  tokens are stored as SHA-256 hashes. Nobody can read a password back ([auth.md](auth.md)).
- **Tests:** `UserServiceTest.createStoresLowerCaseNamesAndAHash` (the hash starts with `{bcrypt}`,
  doesn't contain the password, and matches it), `AuthServiceTest`.
- **Show it (dev):** only the prefix (algorithm and cost), never a full hash:

  ```bash
  docker compose -f compose.yaml -f compose.dev.yaml exec -T postgres psql -U postgres -d user_db \
    -c "SELECT username, left(password_hash, 15) AS hash_prefix FROM users ORDER BY username LIMIT 5" </dev/null
  ```

### Roles

- **How:** the gateway and every service check the JWT (RS256); every service checks the role, with
  one `RoleHierarchy` (`ADMIN` > `TRAVEL_MANAGER` > `TRAVELER`). A route nobody opened is `ADMIN`
  only. No token 401, wrong role 403, both ProblemDetail. The list:
  [contracts.md](contracts.md#9-who-can-call-what).
- **Tests:** `SecurityTest` in each service, `GatewaySecurityTest`, `OwnAccountControllerTest`, and
  the controller tests' 401/403 cases (for example `UserControllerTest.otherRolesGive403`).
- **Show it (dev):** `curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/api/users`
  prints `401`; log in as a traveler in the browser and open `/users`: the guard sends you home, and
  the API call with that token answers 403.

### TLS

- **How:** Caddy is the only public entry, with a Let's Encrypt certificate (issuer pinned), HTTP
  redirected to HTTPS, and HSTS ([ops/caddy.md](ops/caddy.md), ADR-016). Traffic between services
  stays on internal Docker networks, without TLS (Known limits).
- **Tests:** no automated test; the checks and their output are in
  [ops/caddy.md](ops/caddy.md).
- **Show it:**

  ```bash
  curl -sI http://travel.ayoubnachti.dev | head -n 3          # 308, Location: https://...
  curl -sI https://travel.ayoubnachti.dev | grep -i strict-transport
  openssl s_client -connect travel.ayoubnachti.dev:443 -servername travel.ayoubnachti.dev </dev/null 2>/dev/null \
    | openssl x509 -noout -issuer                             # O=Let's Encrypt
  ```

### Privacy

- **How:** the public `/privacy` page says in plain words what we store, why, who sees it, the
  PayPal card fields, the login cookie, how to delete the account and what stays anonymous. Any
  user can delete their own account on My profile (`DELETE /api/users/me`, id from the token only):
  the same path as the admin's delete, with `user.deleted` written in the same transaction. Booking
  then cancels upcoming trips **without a refund** and keeps past ones with `user_id` null; ratings
  and reports lose their author; catalog drops the user from the graph ([user-events.md](user-events.md)).
  Card numbers never reach us (question 7 above).
- **Tests:** `OwnAccountControllerTest` (204 for every role with the cookie cleared, 401, both 409s),
  `UserServiceTest` (`deletingMyOwnAccount*`: event before the delete, last ADMIN, manager with
  travels), `UserPersistenceIntegrationTest.deletingMyOwnAccountDeletesTheRowAndWritesUserDeleted`,
  `UserDeletedListenerTest` (booking), `feedback-pages.spec.ts` "TP-110 delete my account",
  `auth.service.spec.ts`, `privacy-page.spec.ts`.
- **Show it:** open `/privacy` logged out. Then sign up a throwaway account, open My profile, click
  "Delete my account", read the panel, confirm: you land on the login page, and logging in with
  that account answers "Invalid username or password".
- **Limits, written not fixed:** a deleted user's access token still works for up to 15 minutes; no
  Content Security Policy yet; no login rate limit. All three are in Known limits below.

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
| A deleted user's access token still works up to 15 min (`user` answers 404, other services don't ask `user`) | [auth.md](auth.md), [user-events.md](user-events.md) |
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
