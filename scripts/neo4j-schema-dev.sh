#!/usr/bin/env bash
# Apply the Neo4j graph schema to the local dev Neo4j (ADR-008):
# - runs neo4j/constraints.cypher with cypher-shell inside the container
# - every statement uses IF NOT EXISTS, so the script is safe to re-run
# - proof: lists the constraints and indexes that now exist
# Dev only: on the server, Ansible applies the same file (TP-23+).
set -euo pipefail

cd "$(dirname "$0")/.."

SCHEMA=neo4j/constraints.cypher
EXPECTED_CONSTRAINTS=5

die() { printf 'neo4j-schema-dev: ERROR: %s\n' "$*" >&2; exit 1; }
log() { printf '==> %s\n' "$*"; }

# Read a value from .env without sourcing it; drop CR from Windows line endings.
env_get() { sed -n "s/^$1=//p" .env | tr -d '\r' | tail -n 1; }

dc() { docker compose -f compose.yaml -f compose.dev.yaml "$@"; }
# cypher-shell reads the password from NEO4J_PASSWORD, so it never appears on a command line.
cypher() { dc exec -T -e NEO4J_USERNAME=neo4j -e NEO4J_PASSWORD="$NEO4J_PW" neo4j \
  cypher-shell -a bolt://127.0.0.1:7687 --format plain "$@"; }

[ -f .env ] || die ".env not found: run ./scripts/dev-up.sh"
[ -f "$SCHEMA" ] || die "missing $SCHEMA"
NEO4J_PW="$(env_get NEO4J_PASSWORD)"
[ -n "$NEO4J_PW" ] || die "NEO4J_PASSWORD is empty in .env"

log "Waiting for Neo4j to accept Bolt connections"
for _ in $(seq 1 30); do
  if cypher 'RETURN 1;' >/dev/null 2>&1; then ready=1; break; fi
  sleep 2
done
[ "${ready:-0}" = 1 ] || die "Neo4j not reachable over Bolt after 60 s: check 'docker compose -f compose.yaml -f compose.dev.yaml logs neo4j'"

log "Applying $SCHEMA"
tr -d '\r' < "$SCHEMA" | cypher >/dev/null

log "Checking the schema"
constraints="$(cypher 'SHOW CONSTRAINTS YIELD name, type RETURN name, type ORDER BY name;' | tr -d '\r')"
printf '%s\n' "$constraints" | sed 's/^/    /'
count="$(printf '%s\n' "$constraints" | grep -c 'UNIQUENESS' || true)"
[ "$count" -eq "$EXPECTED_CONSTRAINTS" ] || die "expected $EXPECTED_CONSTRAINTS uniqueness constraints, found $count"
cypher 'SHOW INDEXES YIELD name, type, owningConstraint WHERE owningConstraint IS NULL AND type <> "LOOKUP" RETURN name, type ORDER BY name;' \
  | tr -d '\r' | sed 's/^/    /'

log "Neo4j schema applied: $count uniqueness constraints"
