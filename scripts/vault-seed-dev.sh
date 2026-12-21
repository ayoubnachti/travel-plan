#!/usr/bin/env bash
# Seed the local dev Vault (compose.dev.yaml, dev mode) for Travel-Plan.
# - one read-only policy per service (vault/policies/<service>.hcl)
# - one AppRole per service
# - fake DB and RabbitMQ credentials, catalog's Elasticsearch and Neo4j logins, payment's PayPal
#   sandbox app, the seeded ADMIN login and a dev JWT RS256 keypair in KV v2 (mount "secret/")
# - .env.vault (git-ignored): role_id + secret_id per service
# - proof of least privilege: each AppRole reads only its own path
# Safe to re-run. Dev only: never point this at a real Vault.
set -euo pipefail

cd "$(dirname "$0")/.."

SERVICES=(user travel booking payment catalog)
# Services with a PostgreSQL database (catalog has none: Elasticsearch and Neo4j, TP-101).
DB_SERVICES=(user travel booking payment)
# Services that publish or consume events (TP-17) get RabbitMQ credentials.
RABBITMQ_SERVICES=(user travel booking catalog)

# The secret each AppRole must read in the least-privilege check (and the one the previous service
# must be refused on): its DB login, or Elasticsearch for catalog.
proof_path() {
  case "$1" in
    catalog) printf 'secret/catalog/elasticsearch' ;;
    *)       printf 'secret/%s/db' "$1" ;;
  esac
}

die() { printf 'vault-seed-dev: ERROR: %s\n' "$*" >&2; exit 1; }
log() { printf '==> %s\n' "$*"; }
upper() { printf '%s' "$1" | tr '[:lower:]' '[:upper:]'; }

# Read a value from .env without sourcing it; drop CR from Windows line endings.
env_get() { sed -n "s/^$1=//p" .env | tr -d '\r' | tail -n 1; }

dc() { docker compose -f compose.yaml -f compose.dev.yaml "$@"; }
# Vault CLI inside the container. -T allows piping files on stdin.
v_root() { dc exec -T -e VAULT_TOKEN="$ROOT_TOKEN" vault vault "$@"; }
v_as()   { local token="$1"; shift; dc exec -T -e VAULT_TOKEN="$token" vault vault "$@"; }

[ -f .env ] || die ".env not found: run ./scripts/dev-up.sh or copy .env.example to .env"
ROOT_TOKEN="$(env_get VAULT_DEV_ROOT_TOKEN)"
[ -n "$ROOT_TOKEN" ] || die "VAULT_DEV_ROOT_TOKEN is empty in .env"
command -v openssl >/dev/null || die "openssl not found (Git Bash, macOS and Linux ship it)"

log "Checking dev Vault is running and unsealed"
v_root status >/dev/null 2>&1 || die "Vault not reachable or sealed: run 'docker compose -f compose.yaml -f compose.dev.yaml up -d --wait vault'"

log "Writing policies"
for s in "${SERVICES[@]}"; do
  [ -f "vault/policies/$s.hcl" ] || die "missing vault/policies/$s.hcl"
  v_root policy write "$s" - < "vault/policies/$s.hcl" >/dev/null
done

log "Enabling AppRole auth (if needed)"
auth_methods="$(v_root auth list -format=json)"
case "$auth_methods" in
  *'"approle/"'*) ;;
  *) v_root auth enable approle >/dev/null ;;
esac

log "Writing AppRoles"
for s in "${SERVICES[@]}"; do
  v_root write "auth/approle/role/$s" \
    token_policies="$s" token_ttl=1h token_max_ttl=24h \
    secret_id_ttl=0 secret_id_num_uses=0 >/dev/null
done

log "Writing fake DB credentials"
for s in "${DB_SERVICES[@]}"; do
  var="$(upper "$s")_DB_PASSWORD"
  password="$(env_get "$var")"
  [ -n "$password" ] || die "$var is empty in .env"
  v_root kv put "secret/$s/db" username="${s}_svc" password="$password" >/dev/null
done

log "Writing the Grafana admin password"
grafana_password="$(env_get GRAFANA_ADMIN_PASSWORD)"
[ -n "$grafana_password" ] || die "GRAFANA_ADMIN_PASSWORD is empty in .env"
v_root kv put secret/infra/grafana password="$grafana_password" >/dev/null
unset grafana_password

log "Writing fake RabbitMQ credentials"
for s in "${RABBITMQ_SERVICES[@]}"; do
  var="$(upper "$s")_RABBITMQ_PASSWORD"
  password="$(env_get "$var")"
  [ -n "$password" ] || die "$var is empty in .env"
  v_root kv put "secret/$s/rabbitmq" username="${s}_svc" password="$password" >/dev/null
done

log "Writing catalog's Elasticsearch and Neo4j logins"
password="$(env_get ELASTIC_PASSWORD)"
[ -n "$password" ] || die "ELASTIC_PASSWORD is empty in .env"
v_root kv put secret/catalog/elasticsearch username=elastic password="$password" >/dev/null
password="$(env_get NEO4J_PASSWORD)"
[ -n "$password" ] || die "NEO4J_PASSWORD is empty in .env"
v_root kv put secret/catalog/neo4j username=neo4j password="$password" >/dev/null
unset password

# PayPal sandbox app for payment (read in L7). .env.example has fake values; a real sandbox app from
# developer.paypal.com goes in your own .env only.
log "Writing payment's PayPal sandbox app"
client_id="$(env_get PAYPAL_CLIENT_ID)"
client_secret="$(env_get PAYPAL_CLIENT_SECRET)"
[ -n "$client_id" ] || die "PAYPAL_CLIENT_ID is empty in .env"
[ -n "$client_secret" ] || die "PAYPAL_CLIENT_SECRET is empty in .env"
v_root kv put secret/payment/paypal client-id="$client_id" client-secret="$client_secret" >/dev/null
unset client_id client_secret

log "Writing the seeded ADMIN login"
password="$(env_get USER_ADMIN_PASSWORD)"
[ -n "$password" ] || die "USER_ADMIN_PASSWORD is empty in .env"
v_root kv put secret/user/admin username=admin password="$password" >/dev/null
unset password

if v_root kv get secret/user/jwt >/dev/null 2>&1; then
  log "JWT keypair already present: kept"
else
  log "Generating dev JWT RS256 keypair (in memory, never written to disk)"
  private_key="$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048)"
  public_key="$(printf '%s\n' "$private_key" | openssl pkey -pubout)"
  printf '%s\n' "$private_key" | v_root kv put   secret/user/jwt private_key=- >/dev/null
  printf '%s\n' "$public_key"  | v_root kv patch secret/user/jwt public_key=-  >/dev/null
  unset private_key public_key
fi

log "Writing .env.vault"
{
  echo "# Generated by scripts/vault-seed-dev.sh on $(date -u +%Y-%m-%dT%H:%M:%SZ). Do not edit or commit."
  echo "# Dev-only AppRole credentials. Each service must receive only its own pair."
  for s in "${SERVICES[@]}"; do
    up="$(upper "$s")"
    role_id="$(v_root read -field=role_id "auth/approle/role/$s/role-id" | tr -d '\r')"
    secret_id="$(v_root write -f -field=secret_id "auth/approle/role/$s/secret-id" | tr -d '\r')"
    echo "${up}_VAULT_ROLE_ID=$role_id"
    echo "${up}_VAULT_SECRET_ID=$secret_id"
  done
} > .env.vault.tmp
mv .env.vault.tmp .env.vault

log "Checking least privilege"
n=${#SERVICES[@]}
for i in "${!SERVICES[@]}"; do
  s="${SERVICES[$i]}"
  other="${SERVICES[$(( (i + 1) % n ))]}"
  up="$(upper "$s")"
  role_id="$(sed -n "s/^${up}_VAULT_ROLE_ID=//p" .env.vault)"
  secret_id="$(sed -n "s/^${up}_VAULT_SECRET_ID=//p" .env.vault)"
  token="$(dc exec -T vault vault write -field=token auth/approle/login \
    role_id="$role_id" secret_id="$secret_id" | tr -d '\r')"
  [ -n "$token" ] || die "$s: AppRole login failed"

  own="$(proof_path "$s")"
  foreign="$(proof_path "$other")"

  v_as "$token" kv get -field=username "$own" >/dev/null \
    || die "$s: cannot read its own $own"

  if out="$(v_as "$token" kv get "$foreign" 2>&1)"; then
    die "$s: CAN read $foreign (policy too wide)"
  fi
  case "$out" in
    *"permission denied"*) printf '    %-8s %s: read ok | %s: denied\n' "$s" "$own" "$foreign" ;;
    *) die "$s: unexpected error reading $foreign: $out" ;;
  esac
done

log "Dev Vault seeded: ${#SERVICES[@]} services, credentials in .env.vault"