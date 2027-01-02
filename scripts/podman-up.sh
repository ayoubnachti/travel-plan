#!/usr/bin/env bash
# Starts the dev stack where `docker compose` is podman-compose (1.6.0 on the audit machine),
# instead of scripts/dev-up.sh. podman-compose differs from Docker Compose v2 (seen 2026-12-19):
#   - it keeps only the LAST --env-file: .env and .env.vault are merged into one file;
#   - it ignores deploy.replicas and keeps only the LAST --scale: each replicated service is
#     scaled to 2 on its own, one command per service;
#   - it names containers project_service_n: containers are found by their compose labels.
# Steps:
#   1. stop what runs (volumes are kept), so a re-run starts clean;
#   2. ./scripts/dev-up.sh: prerequisites, .env, Vault seed, store provisioning. Its last step
#      (`up --wait` with two --env-file) fails under podman-compose: expected, ignored;
#   3. .env + .env.vault -> .env.merged (mode 0600, git-ignored), then `up -d --build`;
#   4. user, travel, booking, payment and catalog to 2 replicas, one at a time;
#   5. wait until every container is healthy, print them; fail after PODMAN_UP_TIMEOUT seconds.
# Env: PODMAN_UP_TIMEOUT  optional, seconds to wait for healthy containers (default 600)
# Run: ./scripts/podman-up.sh
set -euo pipefail

cd "$(dirname "$0")/.."

PROJECT=travel-plan
SCALED_SERVICES=(user travel booking payment catalog)
TIMEOUT="${PODMAN_UP_TIMEOUT:-600}"

die() { printf 'podman-up: ERROR: %s\n' "$*" >&2; exit 1; }
log() { printf '==> %s\n' "$*"; }
dc()  { docker compose -f compose.yaml -f compose.dev.yaml "$@"; }
dc_merged() { docker compose --env-file .env.merged -f compose.yaml -f compose.dev.yaml "$@"; }

[[ "$TIMEOUT" =~ ^[0-9]+$ ]] || die "PODMAN_UP_TIMEOUT must be a number of seconds"
command -v docker >/dev/null || die "docker not found (on the audit machine: podman with podman-compose)"

# Names and states of this project's containers, one "name<TAB>status" per line.
project_containers() {
  docker ps -a --filter "label=com.docker.compose.project=${PROJECT}" \
    --format '{{.Names}}\t{{.Status}}' | tr -d '\r'
}

log "Stopping the running stack (volumes are kept)"
if [ -f .env.merged ]; then
  dc_merged down || true
else
  dc down || true
fi
leftover="$(docker ps -aq --filter "label=com.docker.compose.project=${PROJECT}" | tr -d '\r')"
if [ -n "$leftover" ]; then
  # Scaled replicas that down did not remove. Containers only: volumes stay.
  # shellcheck disable=SC2086
  docker rm -f $leftover >/dev/null
  echo "    removed leftover containers"
fi

log "Running dev-up.sh (its last step fails under podman-compose: expected)"
./scripts/dev-up.sh || echo "    dev-up.sh failed as expected, continuing"

[ -f .env.vault ] || die ".env.vault is missing: the Vault seed in dev-up.sh did not finish, see its output above"
[ -f .env ] || die ".env is missing: dev-up.sh did not create it, see its output above"

log "Merging .env and .env.vault into .env.merged"
if command -v git >/dev/null && git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  git check-ignore -q .env.merged || die ".env.merged is not ignored by git: fix .gitignore first"
fi
(
  umask 077
  # .env.vault last: with a key in both files, its value wins (as with two --env-file in Compose v2).
  { tr -d '\r' < .env; echo; tr -d '\r' < .env.vault; echo; } > .env.merged.tmp
)
chmod 0600 .env.merged.tmp
mv .env.merged.tmp .env.merged

log "Building and starting the stack"
dc_merged up -d --build

for service in "${SCALED_SERVICES[@]}"; do
  log "Scaling $service to 2 replicas"
  dc_merged up -d --no-deps --scale "${service}=2" "$service"
done

log "Waiting until every container is healthy (at most ${TIMEOUT} s)"
deadline=$(( $(date +%s) + TIMEOUT ))
while :; do
  states="$(project_containers)"
  not_ready="$(printf '%s\n' "$states" | awk -F'\t' 'NF && ($2 !~ /^Up/ || $2 ~ /\((starting|unhealthy|health: starting)\)/)')"
  missing=""
  for service in "${SCALED_SERVICES[@]}"; do
    running="$(docker ps -q --filter "label=com.docker.compose.project=${PROJECT}" \
      --filter "label=com.docker.compose.service=${service}" | tr -d '\r' | grep -c . || true)"
    [ "$running" -ge 2 ] || missing+=" ${service}(${running}/2)"
  done
  if [ -n "$states" ] && [ -z "$not_ready" ] && [ -z "$missing" ]; then
    break
  fi
  if [ "$(date +%s)" -ge "$deadline" ]; then
    printf '%s\n' "$states" >&2
    [ -z "$not_ready" ] || printf '\nNot healthy:\n%s\n' "$not_ready" >&2
    [ -z "$missing" ] || printf '\nMissing replicas:%s\n' "$missing" >&2
    die "the stack is not healthy after ${TIMEOUT} s. Logs: docker logs <container name>"
  fi
  sleep 10
done

printf '%s\n' "$states" | sort
cat <<'EOF'

Travel-Plan dev stack is up (podman). Gateway: http://127.0.0.1:8080/api/...
Routing through the gateway starts about 60-90 s after "healthy" (Eureka refresh cycles).
  Status: docker compose --env-file .env.merged -f compose.yaml -f compose.dev.yaml ps
  Stop:   docker compose --env-file .env.merged -f compose.yaml -f compose.dev.yaml down
EOF
