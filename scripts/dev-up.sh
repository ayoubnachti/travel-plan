#!/usr/bin/env bash
# One command to run Travel-Plan locally from a fresh clone:
#   1. check prerequisites
#   2. prepare .env from .env.example (fake dev values)
#   3. start the dev Vault and seed it (scripts/vault-seed-dev.sh)
#   4. start PostgreSQL and create one database + user per service (scripts/postgres-provision-dev.sh)
#   5. start Neo4j and apply its constraints (scripts/neo4j-schema-dev.sh)
#   6. start RabbitMQ: vhost, one user per service, guest removed (scripts/rabbitmq-provision-dev.sh);
#      Elasticsearch starts with the stores (no provisioning: its login is the built-in "elastic" user)
#   7. build and start the whole stack, wait until every container is healthy
# Safe to re-run. Stop with: docker compose -f compose.yaml -f compose.dev.yaml down
set -euo pipefail

cd "$(dirname "$0")/.."

die() { printf 'dev-up: ERROR: %s\n' "$*" >&2; exit 1; }
log() { printf '==> %s\n' "$*"; }
dc()  { docker compose -f compose.yaml -f compose.dev.yaml "$@"; }
dc_with_vault() { docker compose --env-file .env --env-file .env.vault -f compose.yaml -f compose.dev.yaml "$@"; }

log "Checking prerequisites"
command -v docker >/dev/null           || die "docker not found: install Docker Desktop (Windows/macOS) or Docker Engine (Linux)"
docker info >/dev/null 2>&1            || die "Docker daemon not running: start Docker Desktop and retry"
docker compose version >/dev/null 2>&1 || die "Docker Compose v2 not found (need 'docker compose', not 'docker-compose')"
command -v openssl >/dev/null          || die "openssl not found"

log "Preparing .env"
if [ ! -f .env ]; then
  cp .env.example .env
  echo "    created .env from .env.example"
fi
if grep -q $'\r' .env; then
  tr -d '\r' < .env > .env.tmp && mv .env.tmp .env
  echo "    converted .env to LF line endings"
fi
# Append keys that .env.example has and .env lacks (e.g. after a git pull).
while IFS= read -r line; do
  case "$line" in ''|'#'*) continue ;; esac
  key="${line%%=*}"
  if ! grep -q "^${key}=" .env; then
    [ -n "$(tail -c1 .env)" ] && echo >> .env
    printf '%s\n' "$line" >> .env
    echo "    added missing key $key from .env.example"
  fi
done < <(tr -d '\r' < .env.example)

log "Preparing Grafana admin secret"
mkdir -p .secrets
grafana_password="$(sed -n 's/^GRAFANA_ADMIN_PASSWORD=//p' .env | tr -d '\r' | tail -n 1)"
[ -n "$grafana_password" ] || die "GRAFANA_ADMIN_PASSWORD is empty in .env"
printf '%s' "$grafana_password" > .secrets/grafana_admin_password.tmp
chmod 0600 .secrets/grafana_admin_password.tmp
mv .secrets/grafana_admin_password.tmp .secrets/grafana_admin_password
unset grafana_password

log "Starting dev Vault"
dc up -d --wait vault

log "Seeding dev Vault"
./scripts/vault-seed-dev.sh

log "Starting PostgreSQL, Neo4j, RabbitMQ and Elasticsearch"
# Elasticsearch needs no provisioning, but it starts here: booting it together with the 14 Spring
# containers made some of them miss their health check window on a 4-CPU Docker Desktop (TP-101).
# catalog itself does not depend on it.
dc up -d --wait postgres neo4j rabbitmq elasticsearch

log "Provisioning PostgreSQL"
./scripts/postgres-provision-dev.sh

log "Applying the Neo4j schema"
./scripts/neo4j-schema-dev.sh

log "Provisioning RabbitMQ"
./scripts/rabbitmq-provision-dev.sh

log "Building and starting the stack (first build takes a few minutes)"
[ -f .env.vault ] || die ".env.vault not found after Vault seeding"
dc_with_vault up -d --build --wait

cat <<'EOF'

Travel-Plan dev stack is up.
  Gateway (API)     http://127.0.0.1:8080/api/...
  Eureka dashboard  http://127.0.0.1:8761
  Vault (dev mode)  http://127.0.0.1:8200   root token: VAULT_DEV_ROOT_TOKEN in .env
  PostgreSQL        127.0.0.1:5432          <service>_db / <service>_svc, passwords in Vault secret/<service>/db
  Neo4j Browser     http://127.0.0.1:7474   connect to bolt://127.0.0.1:7687, user neo4j, NEO4J_PASSWORD in .env
  RabbitMQ UI       http://127.0.0.1:15672  user admin, RABBITMQ_ADMIN_PASSWORD in .env
  Elasticsearch     no port: docker compose -f compose.yaml -f compose.dev.yaml exec elasticsearch curl -u elastic http://127.0.0.1:9200
  Grafana (traces)  http://127.0.0.1:3000   user admin, GRAFANA_ADMIN_PASSWORD in .env (docs/observability.md)
Routing through the gateway starts about 60-90 s after "healthy" (Eureka refresh cycles).
  Status: docker compose -f compose.yaml -f compose.dev.yaml ps
  Stop:   docker compose -f compose.yaml -f compose.dev.yaml down
EOF

# Last, so it stays visible: the stack runs with the fake PayPal keys, only paying does not.
case "$(sed -nE 's/^PAYPAL_CLIENT_(ID|SECRET)=//p' .env)" in
  *dev-only-paypal*)
    printf '\nWARNING: .env still has the fake PayPal keys: paying answers 503, the rest works.\n'
    printf '  Put a SANDBOX app from developer.paypal.com in PAYPAL_CLIENT_ID and PAYPAL_CLIENT_SECRET,\n'
    printf '  then run ./scripts/dev-up.sh again.\n' ;;
esac
