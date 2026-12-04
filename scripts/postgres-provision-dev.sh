#!/usr/bin/env bash
# Provision the local dev PostgreSQL for Travel-Plan (ADR-007):
# - one database <service>_db owned by one user <service>_svc, per service
# - passwords read from dev Vault (secret/<service>/db), the single source of truth
# - CONNECT revoked from PUBLIC, so each user can only open its own database
# - proof of least privilege: each user connects to its own database and is refused on another
# Safe to re-run: creates only what is missing and re-applies passwords and grants.
# Dev only: on the server, Ansible does the same (TP-23+).
set -euo pipefail

cd "$(dirname "$0")/.."

SERVICES=(user travel booking payment)

die() { printf 'postgres-provision-dev: ERROR: %s\n' "$*" >&2; exit 1; }
log() { printf '==> %s\n' "$*"; }

# Read a value from .env without sourcing it; drop CR from Windows line endings.
env_get() { sed -n "s/^$1=//p" .env | tr -d '\r' | tail -n 1; }

dc() { docker compose -f compose.yaml -f compose.dev.yaml "$@"; }
v_root() { dc exec -T -e VAULT_TOKEN="$ROOT_TOKEN" vault vault "$@"; }
# Superuser psql over the container's local socket (the image trusts local connections).
psql_admin() { dc exec -T postgres psql -X -q -v ON_ERROR_STOP=1 -U postgres -d postgres "$@"; }
# psql \set value: single-quoted; backslashes doubled first, then ' doubled.
psql_quote() { local v="${1//\\/\\\\}"; v="${v//\'/\'\'}"; printf "'%s'" "$v"; }

[ -f .env ] || die ".env not found: run ./scripts/dev-up.sh"
ROOT_TOKEN="$(env_get VAULT_DEV_ROOT_TOKEN)"
[ -n "$ROOT_TOKEN" ] || die "VAULT_DEV_ROOT_TOKEN is empty in .env"

log "Checking dev Vault and PostgreSQL are up"
v_root status >/dev/null 2>&1 || die "Vault not reachable: run ./scripts/dev-up.sh"
dc exec -T postgres pg_isready -q -h 127.0.0.1 -U postgres -d postgres \
  || die "PostgreSQL not ready: run 'docker compose -f compose.yaml -f compose.dev.yaml up -d --wait postgres'"

log "Locking down the default databases"
psql_admin <<'SQL'
REVOKE CONNECT ON DATABASE postgres  FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

declare -A PASSWORDS
for s in "${SERVICES[@]}"; do
  role="${s}_svc"
  db="${s}_db"

  username="$(v_root kv get -field=username "secret/$s/db" | tr -d '\r')" \
    || die "$s: cannot read secret/$s/db from Vault (run ./scripts/vault-seed-dev.sh)"
  password="$(v_root kv get -field=password "secret/$s/db" | tr -d '\r')"
  [ "$username" = "$role" ] || die "$s: Vault username is '$username', expected '$role' (ADR-007)"
  [ -n "$password" ] || die "$s: empty password in secret/$s/db"
  PASSWORDS[$s]="$password"

  log "Provisioning $db (owner $role)"
  # The password goes in on stdin, never on a command line.
  {
    printf '\\set role %s\n' "$(psql_quote "$role")"
    printf '\\set db %s\n'   "$(psql_quote "$db")"
    printf '\\set pw %s\n'   "$(psql_quote "$password")"
    cat <<'SQL'
SELECT format('CREATE ROLE %I LOGIN', :'role')
 WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'role') \gexec
ALTER ROLE :"role" WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD :'pw';
SELECT format('CREATE DATABASE %I OWNER %I', :'db', :'role')
 WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = :'db') \gexec
ALTER DATABASE :"db" OWNER TO :"role";
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
SQL
  } | psql_admin
done

log "Checking least privilege"
n=${#SERVICES[@]}
for i in "${!SERVICES[@]}"; do
  s="${SERVICES[$i]}"
  other="${SERVICES[$(( (i + 1) % n ))]}"
  as_svc() { dc exec -T -e PGPASSWORD="${PASSWORDS[$s]}" postgres \
    psql -X -h 127.0.0.1 -U "${s}_svc" -d "$1" -tAc 'SELECT current_user'; }

  [ "$(as_svc "${s}_db" | tr -d '\r')" = "${s}_svc" ] || die "$s: ${s}_svc cannot connect to ${s}_db"

  if out="$(as_svc "${other}_db" 2>&1)"; then
    die "$s: ${s}_svc CAN connect to ${other}_db (grants too wide)"
  fi
  case "$out" in
    *"permission denied for database"*) printf '    %-8s own db: ok | %s_db: denied\n' "$s" "$other" ;;
    *) die "$s: unexpected error connecting to ${other}_db: $out" ;;
  esac
done

log "PostgreSQL provisioned: ${#SERVICES[@]} databases, one owner user each"
