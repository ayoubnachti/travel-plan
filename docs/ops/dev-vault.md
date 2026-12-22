# Dev Vault

Local HashiCorp Vault for development. `./scripts/dev-up.sh` starts and seeds it.
All values are fake dev placeholders. Real secrets live only in the server Vault.

## Explain it in the audit

1. **Dev only.** Dev mode: in memory, unsealed on start, plain HTTP, reachable on `127.0.0.1` only.
   Every value is fake. The server Vault is a different setup (ADR-016).
2. **What it holds:** each service's PostgreSQL and RabbitMQ login, `catalog`'s Elasticsearch and
   Neo4j logins, `payment`'s PayPal sandbox app, the JWT key pair and the seeded admin login.
   `scripts/vault-seed-dev.sh` writes them again on every `dev-up`.
3. **One policy per service.** Each grants `read` on `secret/data/<service>/*` and nothing else. Each
   service logs in with its own AppRole. Gateway and discovery have none: they need no secrets.
4. **Checked on every run.** The seed script logs in as each AppRole, reads its own path, and must
   get `permission denied` on the next service's path. Any other result fails the script.
5. **A container gets only its own login** (`role_id` + `secret_id`), never the whole `.env.vault`.
6. **No secrets, no start.** No `optional:` import and `fail-fast: true`: a service never starts
   without its secrets.
7. **Hardening:** uid 100, read-only root filesystem, `cap_drop: ALL`, `no-new-privileges`, no
   `IPC_LOCK`.

## What it is

- Image `hashicorp/vault:2.2.2`, defined only in `compose.dev.yaml`.
- Dev mode (`server -dev -dev-no-store-token`): in-memory, auto-unsealed, plain HTTP.
- On the internal `data` network, plus `devhost` so that `127.0.0.1:8200` works from your machine (ADR-017, TP-27).
- Root token: `VAULT_DEV_ROOT_TOKEN` in `.env`.
- A restart wipes all data. `dev-up.sh` seeds it again on every run.

## What dev-up seeds

`scripts/vault-seed-dev.sh` runs the vault CLI inside the container
(`docker compose exec -T`) and pipes files on stdin. You don't need a Vault CLI on the host.

KV v2 engine mounted at `secret/`:

| Path | Keys | Who can read |
|---|---|---|
| `secret/user/db` | `username` (`user_svc`), `password` (from `.env`) | `user` AppRole |
| `secret/travel/db` | `username` (`travel_svc`), `password` (from `.env`) | `travel` AppRole |
| `secret/booking/db` | `username` (`booking_svc`), `password` (from `.env`) | `booking` AppRole |
| `secret/payment/db` | `username` (`payment_svc`), `password` (from `.env`) | `payment` AppRole |
| `secret/user/rabbitmq` | `username` (`user_svc`), `password` (from `.env`) | `user` AppRole |
| `secret/travel/rabbitmq` | `username` (`travel_svc`), `password` (from `.env`) | `travel` AppRole |
| `secret/booking/rabbitmq` | `username` (`booking_svc`), `password` (from `.env`) | `booking` AppRole |
| `secret/catalog/rabbitmq` | `username` (`catalog_svc`), `password` (`CATALOG_RABBITMQ_PASSWORD` from `.env`) | `catalog` AppRole |
| `secret/catalog/elasticsearch` | `username` (`elastic`), `password` (`ELASTIC_PASSWORD` from `.env`) | `catalog` AppRole |
| `secret/catalog/neo4j` | `username` (`neo4j`), `password` (`NEO4J_PASSWORD` from `.env`) | `catalog` AppRole |
| `secret/payment/paypal` | `client-id`, `client-secret` (`PAYPAL_CLIENT_ID`, `PAYPAL_CLIENT_SECRET` from `.env`) | `payment` AppRole |
| `secret/user/jwt` | `private_key` (PKCS#8 PEM), `public_key` (X.509 SubjectPublicKeyInfo PEM) (RS256, 2048-bit) | `user` AppRole |
| `secret/user/admin` | `username` (`admin`), `password` (`USER_ADMIN_PASSWORD` from `.env`) | `user` AppRole |

`payment` has no RabbitMQ user: it neither publishes nor consumes events in phase 1.
`catalog` has no `secret/catalog/db`: it has no PostgreSQL database (TP-101). Its Elasticsearch
login is the built-in `elastic` user and its Neo4j login the `neo4j` user, the same passwords the
containers start with (ADR-006 amendment, TP-101).
The PostgreSQL and RabbitMQ provisioning scripts read these paths, so the database
and broker passwords always match what the services will fetch.

`secret/payment/paypal` is the PayPal app `payment` uses in L7. The values in `.env.example` are
fake and enough to start the stack. For L7, put a real **sandbox** app from developer.paypal.com
in your own `.env` (never commit it, never a live app); the next `dev-up` writes it to Vault.

The JWT keypair is generated in memory with openssl, and only if it is missing.
Re-runs keep the existing keypair.

`secret/user/admin` is the login of the seeded ADMIN (ADR-013). The `user` service creates
that account on first start if no ADMIN exists yet. Changing `USER_ADMIN_PASSWORD` later
updates Vault on the next `dev-up`, but not an account that already exists.

The script also writes `.env.vault` (git-ignored) with `<SERVICE>_VAULT_ROLE_ID` and
`<SERVICE>_VAULT_SECRET_ID` for each service.

## Policies and AppRoles

- One policy per service, from `vault/policies/<service>.hcl` (`user`, `travel`,
  `booking`, `payment`, `catalog`). Each grants `read` on `secret/data/<service>/*` and nothing else.
- AppRole auth is enabled once.
- One role per service, with that service's policy.

| Setting | Dev value |
|---|---|
| `token_ttl` | 1h |
| `token_max_ttl` | 24h |
| `secret_id_ttl` | none (0) |
| `secret_id_num_uses` | unlimited (0) |

The server uses the same values (TP-24, [vault-server.md](vault-server.md)).

Gateway and discovery have no Vault role: they need no secrets.

## Least-privilege check

At the end of each run, the seed script checks every AppRole:

1. It logs in with its own `role_id` and `secret_id`.
2. It reads its own `secret/<service>/db` (`catalog`, which has no database:
   `secret/catalog/elasticsearch`).
3. It tries to read the next service's path from step 2 and must get `permission denied`
   (`payment` is tried on `secret/catalog/elasticsearch`, `catalog` on `secret/user/db`).

If any step gives another result, the script fails.

## Hardening

The container runs as uid 100 (the image's `vault` user) with:

- non-root user
- read-only root filesystem
- tmpfs on `/tmp`
- `cap_drop: ALL`
- `no-new-privileges`

It does not get `IPC_LOCK`. Dev mode disables mlock itself. The log shows
`Mlock: supported: true, enabled: false`.

## Useful commands

Run from the repo root in bash. They read the token and AppRole credentials from
`.env` and `.env.vault`.

```bash
dc() { docker compose -f compose.yaml -f compose.dev.yaml "$@"; }
ROOT_TOKEN="$(sed -n 's/^VAULT_DEV_ROOT_TOKEN=//p' .env | tr -d '\r')"
```

Status:
```bash
dc exec -T -e VAULT_TOKEN="$ROOT_TOKEN" vault vault status
```

Read a secret as root:
```bash
dc exec -T -e VAULT_TOKEN="$ROOT_TOKEN" vault vault kv get secret/user/db
```

Log in as an AppRole and read its own path:
```bash
ROLE_ID="$(sed -n 's/^USER_VAULT_ROLE_ID=//p' .env.vault)"
SECRET_ID="$(sed -n 's/^USER_VAULT_SECRET_ID=//p' .env.vault)"
TOKEN="$(dc exec -T vault vault write -field=token auth/approle/login \
  role_id="$ROLE_ID" secret_id="$SECRET_ID" | tr -d '\r')"
dc exec -T -e VAULT_TOKEN="$TOKEN" vault vault kv get secret/user/db
```

List policies:
```bash
dc exec -T -e VAULT_TOKEN="$ROOT_TOKEN" vault vault policy list
```

## Services that read Vault

`user` reads `secret/user/db`, `secret/user/jwt` and `secret/user/admin` at startup (TP-13).
`travel` (TP-17) and `booking` (TP-18) read their own `secret/<service>/db` and
`secret/<service>/rabbitmq`. `payment` reads `secret/payment/db` and `secret/payment/paypal`
(TP-101; the PayPal client comes in L7). `catalog` (TP-101) reads `secret/catalog/elasticsearch`,
`secret/catalog/neo4j` and `secret/catalog/rabbitmq`. Rules for every service:

- Each container receives only its own `role_id` and `secret_id`, never the whole
  `.env.vault`. `compose.dev.yaml` maps `<SERVICE>_VAULT_ROLE_ID` / `<SERVICE>_VAULT_SECRET_ID`
  to `SPRING_CLOUD_VAULT_APPROLE_ROLEID` / `SPRING_CLOUD_VAULT_APPROLE_SECRETID`, the same
  names the server uses.
- `dev-up.sh` starts the stack with `--env-file .env --env-file .env.vault`. To rebuild or
  restart one service by hand, pass the same files, or the service starts without its login
  and stops (fail-fast):
  ```bash
  docker compose --env-file .env --env-file .env.vault -f compose.yaml -f compose.dev.yaml up -d --build user
  ```
- Use Spring Cloud Vault contextual locations **with the mount name first**:
  ```yaml
  spring.config.import: vault://secret/user/db?prefix=spring.datasource.
  ```
  The trailing dot is needed. `vault:///user/db` (no mount) reads the wrong path and gets 403.
- **Known bug, worked around:** Spring Cloud Vault 5.1.0 (Spring Cloud 2026.0.0) sends the
  `?prefix=…` part to Vault as part of the secret path, and the KV v2 client rejects it
  ("Path segment must not contain control characters"). Upstream fix: spring-cloud-vault
  gh-1033, commit `15fe504`, not released yet. Each service that uses `?prefix=` carries
  `PathOnlyVaultConfigDataLocationResolver` + a `META-INF/spring.factories` entry that does
  the same as the fix. Delete both once Spring Cloud ships it (ADR-006).
- No `optional:` prefix, and `spring.cloud.vault.fail-fast: true`: a service never starts
  without its secrets.
- Tests without Vault set both `spring.cloud.vault.enabled=false` and
  `spring.config.on-not-found=ignore`. With Vault disabled, Spring Cloud Vault loads nothing
  for a `vault://` import (`VaultConfigDataLoader` returns `null`, 5.1.0), and Boot then
  fails on any import not marked `optional:`. `on-not-found=ignore` is set in tests only, so
  production keeps the mandatory import.
- Do not use the default `vault://` location. It reads `secret/<application-name>` and
  profile paths, which the policy denies.

## Dev vs server

The server Vault is described in ADR-016. It reuses the same `vault/policies/` files.

| | Dev | Server |
|---|---|---|
| Mode | dev (`server -dev`) | server |
| Storage | in-memory, wiped on restart | `file` storage on a Docker volume ([vault-server.md](vault-server.md)) |
| TLS | no (plain HTTP, loopback only) | self-signed certificate made by Ansible ([vault-server.md](vault-server.md)) |
| Unseal | automatic | manual, 3 key parts, any 2 (ADR-016 TP-24 amendment) |
| Root token | fixed, from `.env` | kept offline in the password manager, not revoked ([vault-server.md](vault-server.md)) |
| Deployed by | `scripts/dev-up.sh` (Compose) | Ansible `vault` role (TP-24) |
