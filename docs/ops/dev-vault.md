# Dev Vault

Local HashiCorp Vault for development. `./scripts/dev-up.sh` starts and seeds it.
All values are fake dev placeholders. Real secrets live only in the server Vault.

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
| `secret/user/jwt` | `private_key` (PKCS#8 PEM), `public_key` (X.509 SubjectPublicKeyInfo PEM) (RS256, 2048-bit) | `user` AppRole |
| `secret/user/admin` | `username` (`admin`), `password` (`USER_ADMIN_PASSWORD` from `.env`) | `user` AppRole |

`payment` has no RabbitMQ user: it neither publishes nor consumes events in phase 1.
The PostgreSQL and RabbitMQ provisioning scripts read these paths, so the database
and broker passwords always match what the services will fetch.

The JWT keypair is generated in memory with openssl, and only if it is missing.
Re-runs keep the existing keypair.

`secret/user/admin` is the login of the seeded ADMIN (ADR-013). The `user` service creates
that account on first start if no ADMIN exists yet. Changing `USER_ADMIN_PASSWORD` later
updates Vault on the next `dev-up`, but not an account that already exists.

The script also writes `.env.vault` (git-ignored) with `<SERVICE>_VAULT_ROLE_ID` and
`<SERVICE>_VAULT_SECRET_ID` for each service.

## Policies and AppRoles

- One policy per service, from `vault/policies/<service>.hcl` (`user`, `travel`,
  `booking`, `payment`). Each grants `read` on `secret/data/<service>/*` and nothing else.
- AppRole auth is enabled once.
- One role per service, with that service's policy.

| Setting | Dev value |
|---|---|
| `token_ttl` | 1h |
| `token_max_ttl` | 24h |
| `secret_id_ttl` | none (0) |
| `secret_id_num_uses` | unlimited (0) |

These are dev values. Server values are set in TP-24.

Gateway and discovery have no Vault role: they need no secrets.

## Least-privilege check

At the end of each run, the seed script checks every AppRole:

1. It logs in with its own `role_id` and `secret_id`.
2. It reads its own `secret/<service>/db`.
3. It tries to read the next service's `secret/<other>/db` and must get `permission denied`.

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

## Not done yet

No service reads Vault yet. When one does (TP-13 for `user`, TP-20 for `travel`, and so on):

- Each container must receive only its own `role_id` and `secret_id`, never the whole
  `.env.vault`.
- Use Spring Cloud Vault contextual locations, for example:
  ```yaml
  spring.config.import: vault://secret/user/db?prefix=spring.datasource.
  ```
  The trailing dot is needed.
- Do not use the default `vault://` location. It reads `secret/<application-name>` and
  profile paths, which the policy denies.

## Dev vs server

The server Vault is described in ADR-016. It reuses the same `vault/policies/` files.

| | Dev | Server |
|---|---|---|
| Mode | dev (`server -dev`) | server |
| Storage | in-memory, wiped on restart | Decided in TP-24 |
| TLS | no (plain HTTP, loopback only) | TLS listener |
| Unseal | automatic | Shamir 5/3, manual |
| Root token | fixed, from `.env` | Decided in TP-24 |
| Deployed by | `scripts/dev-up.sh` (Compose) | Ansible `vault` role (TP-24) |
