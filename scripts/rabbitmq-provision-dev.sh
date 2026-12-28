#!/usr/bin/env bash
# Provision the local dev RabbitMQ for Travel-Plan:
# - vhost "travel-plan"
# - one user per service that uses messaging (<service>_svc), password from dev Vault
#   (secret/<service>/rabbitmq). No tags: they cannot log in to the management UI.
#   Rights per service: see service_rights below (TP-18 booking, TP-17 travel, TP-16 user,
#   TP-101 catalog).
# - "admin" (management UI) with the password from .env
# - the default "guest" user deleted
# - proof: each service user can log in, has no tags and no rights outside the vhost
# Passwords go to rabbitmqctl on stdin, never on a command line.
# Safe to re-run. Dev only: on the server, Ansible does the same (TP-23+).
set -euo pipefail

cd "$(dirname "$0")/.."

SERVICES=(user travel booking catalog)
VHOST=travel-plan

die() { printf 'rabbitmq-provision-dev: ERROR: %s\n' "$*" >&2; exit 1; }
log() { printf '==> %s\n' "$*"; }

# Read a value from .env without sourcing it; drop CR from Windows line endings.
env_get() { sed -n "s/^$1=//p" .env | tr -d '\r' | tail -n 1; }

dc() { docker compose -f compose.yaml -f compose.dev.yaml "$@"; }
v_root() { dc exec -T -e VAULT_TOKEN="$ROOT_TOKEN" vault vault "$@"; }
rmq() { dc exec -T rabbitmq rabbitmqctl -q "$@"; }
list() { rmq "$@" --no-table-headers | tr -d '\r'; }

# RabbitMQ rights of a service user on the vhost: configure, write, read (regexes).
# Keep in step with app_rabbitmq_permissions in infra/ansible/roles/app/defaults/main.yml.
# user (TP-16): declares user.events (same arguments as booking) and publishes to it; reads nothing.
# travel (TP-17): declares travel.events (same arguments as booking) and publishes to it; reads nothing.
# booking (TP-18, TP-16): declares travel.events and user.events (same arguments as their owners) and its
# own booking.* queues and dead-letter exchange; binds its queues to both exchanges (needs write on the
# queue, read on the exchange).
# catalog (TP-101, TP-104): declares travel.events (same arguments as its owner, so it can start before
# travel) and its own catalog.* queues and dead-letter exchange, and binds them to travel.events,
# user.events and booking.events (read on those exchanges). No configure right on user.events or
# booking.events: the L9 readers must not declare those as beans (their owners declare them).
service_rights() {
  case "$1" in
    user)    printf '%s\n' '^user\.events$' '^user\.events$' '^$' ;;
    travel)  printf '%s\n' '^travel\.events$' '^travel\.events$' '^$' ;;
    booking) printf '%s\n' '^(travel\.events|user\.events|booking\..*)$' '^booking\..*$' \
               '^(travel\.events|user\.events|booking\..*)$' ;;
    catalog) printf '%s\n' '^(travel\.events|catalog\..*)$' '^catalog\..*$' \
               '^(travel\.events|user\.events|booking\.events|catalog\..*)$' ;;
    *) die "no RabbitMQ rights defined for service '$1'" ;;
  esac
}

# Create the user or update its password (password on stdin), then set its rights.
upsert_user() {
  local user="$1" password="$2" configure="$3" write="$4" read="$5"
  if list list_users | cut -f1 | grep -qx "$user"; then
    printf '%s\n' "$password" | rmq change_password "$user" >/dev/null
  else
    printf '%s\n' "$password" | rmq add_user "$user" >/dev/null
  fi
  rmq set_permissions -p "$VHOST" "$user" "$configure" "$write" "$read" >/dev/null
}

[ -f .env ] || die ".env not found: run ./scripts/dev-up.sh"
ROOT_TOKEN="$(env_get VAULT_DEV_ROOT_TOKEN)"
[ -n "$ROOT_TOKEN" ] || die "VAULT_DEV_ROOT_TOKEN is empty in .env"
ADMIN_PW="$(env_get RABBITMQ_ADMIN_PASSWORD)"
[ -n "$ADMIN_PW" ] || die "RABBITMQ_ADMIN_PASSWORD is empty in .env"

log "Checking dev Vault and RabbitMQ are up"
v_root status >/dev/null 2>&1 || die "Vault not reachable: run ./scripts/dev-up.sh"
dc exec -T rabbitmq rabbitmq-diagnostics -q ping >/dev/null \
  || die "RabbitMQ not ready: run 'docker compose -f compose.yaml -f compose.dev.yaml up -d --wait rabbitmq'"

# Every Vault value first (TP-43): a failed read stops here, before anything is written to RabbitMQ.
log "Reading the service passwords from dev Vault"
declare -A PASSWORDS
for s in "${SERVICES[@]}"; do
  user="${s}_svc"
  username="$(v_root kv get -field=username "secret/$s/rabbitmq" | tr -d '\r')" \
    || die "$s: cannot read secret/$s/rabbitmq from Vault (check VAULT_DEV_ROOT_TOKEN, run ./scripts/vault-seed-dev.sh)"
  password="$(v_root kv get -field=password "secret/$s/rabbitmq" | tr -d '\r')" \
    || die "$s: cannot read the password in secret/$s/rabbitmq from Vault"
  [ "$username" = "$user" ] || die "$s: Vault username is '$username', expected '$user'"
  [ -n "$password" ] || die "$s: empty password in secret/$s/rabbitmq"
  PASSWORDS[$s]="$password"
done

log "Vhost $VHOST"
list list_vhosts name | grep -qx "$VHOST" \
  || rmq add_vhost "$VHOST" --description "Travel-Plan events (outbox relay, TP-17)" >/dev/null

log "Admin user (management UI)"
upsert_user admin "$ADMIN_PW" '.*' '.*' '.*'
rmq set_user_tags admin administrator >/dev/null

for s in "${SERVICES[@]}"; do
  user="${s}_svc"
  log "Service user $user"
  { read -r configure; read -r write; read -r read; } < <(service_rights "$s")
  upsert_user "$user" "${PASSWORDS[$s]}" "$configure" "$write" "$read"
done

if list list_users | cut -f1 | grep -qx guest; then
  log "Deleting the default guest user"
  rmq delete_user guest >/dev/null
fi

log "Checking least privilege"
list list_users | cut -f1 | grep -qx guest && die "guest user still exists"
for s in "${SERVICES[@]}"; do
  user="${s}_svc"
  printf '%s\n' "${PASSWORDS[$s]}" | rmq authenticate_user "$user" >/dev/null \
    || die "$user: cannot authenticate with the password from Vault"
  tags="$(list list_users | awk -F'\t' -v u="$user" '$1 == u { print $2 }')"
  case "$tags" in ''|'[]') ;; *) die "$user has tags '$tags' (must have none)" ;; esac
  vhosts="$(list list_user_permissions "$user" | cut -f1 | paste -sd, -)"
  [ "$vhosts" = "$VHOST" ] || die "$user has rights on '$vhosts', expected only $VHOST"
  printf '    %-12s login: ok | tags: none | rights only on %s\n' "$user" "$VHOST"
done

log "RabbitMQ provisioned: vhost $VHOST, ${#SERVICES[@]} service users, guest removed"
