#!/usr/bin/env bash
# Load test (TP-109): runs loadtest/load.js in the k6 container. Reads only, apart from the logins:
# no booking, payment, feedback or republish. The summary (per action: requests, failed, p50, p95,
# p99, max) goes to loadtest/results/<name>.txt, the raw k6 output next to it as <name>.json.gz.
# Both are git-ignored.
#
# Usage:  scripts/load-test.sh <name>
#   scripts/load-test.sh dev-load
#   VUS=10 RAMP=15 HOLD=30 RAMP_DOWN=10 scripts/load-test.sh dev-short
#   Remote target: export ADMIN_PASSWORD and DEMO_USER_PASSWORD in your shell first (never on the
#   command line), then: BASE_URL=https://travel.ayoubnachti.dev scripts/load-test.sh server-after
#
# Passwords:
#   Local gateway (the default BASE_URL): read from .env if not set (USER_ADMIN_PASSWORD and
#   DEMO_USER_PASSWORD), never printed.
#   Any other target: ADMIN_PASSWORD and DEMO_USER_PASSWORD must be set, or the script refuses.
#   Both go to Docker by name (-e NAME), so the values are never on a command line.
#
# Environment: BASE_URL (default http://host.docker.internal:8080 = the dev gateway seen from a
# container), VUS (50), RAMP (60 s), HOLD (180 s), RAMP_DOWN (30 s), LOGIN_RATE (1 per second),
# TRAVELER_USER, MANAGER_USER, LOGIN_USER (demo users from scripts/demo-data.sh), ADMIN_USER (admin).
set -euo pipefail

K6_IMAGE="grafana/k6:2.4.0"
LOCAL_URL="http://host.docker.internal:8080"

name="${1:?usage: scripts/load-test.sh <name>}"
cd "$(dirname "$0")/.."

BASE_URL="${BASE_URL:-${LOCAL_URL}}"

# Reads one value from .env without printing it.
from_env_file() {
  grep "^$1=" .env | head -n 1 | cut -d= -f2- || true
}

if [[ "${BASE_URL}" == "${LOCAL_URL}" && -f .env ]]; then
  if [[ -z "${ADMIN_PASSWORD:-}" ]]; then ADMIN_PASSWORD="$(from_env_file USER_ADMIN_PASSWORD)"; fi
  if [[ -z "${DEMO_USER_PASSWORD:-}" ]]; then DEMO_USER_PASSWORD="$(from_env_file DEMO_USER_PASSWORD)"; fi
fi
missing=()
[[ -n "${ADMIN_PASSWORD:-}" ]] || missing+=(ADMIN_PASSWORD)
[[ -n "${DEMO_USER_PASSWORD:-}" ]] || missing+=(DEMO_USER_PASSWORD)
if ((${#missing[@]} > 0)); then
  if [[ "${BASE_URL}" == "${LOCAL_URL}" ]]; then
    echo "Missing ${missing[*]}: not in the environment and not in .env (USER_ADMIN_PASSWORD, DEMO_USER_PASSWORD)." >&2
  else
    echo "Refusing to start: set ${missing[*]} in the environment for ${BASE_URL}" \
      "(server: secret/user/admin in Vault, and the demo users' password)." >&2
  fi
  exit 2
fi
export ADMIN_PASSWORD DEMO_USER_PASSWORD

VUS="${VUS:-50}"
RAMP="${RAMP:-60}"
HOLD="${HOLD:-180}"
RAMP_DOWN="${RAMP_DOWN:-30}"
LOGIN_RATE="${LOGIN_RATE:-1}"
total=$((RAMP + HOLD + RAMP_DOWN))
# Access tokens from setup() live 15 minutes.
if ((total > 600)); then
  echo "Refusing to start: RAMP + HOLD + RAMP_DOWN is ${total} s, the limit is 600 s (tokens last 15 min)." >&2
  exit 2
fi

mkdir -p loadtest/results
out="loadtest/results/${name}.txt"
summary="loadtest/results/${name}.summary.txt"
rm -f "${summary}"
k6_log="$(mktemp)"
trap 'rm -f "${k6_log}"' EXIT
# Docker on Windows needs the Windows path of the folder (Git Bash: pwd -W).
work="$(pwd -W 2>/dev/null || pwd)/loadtest"

echo "k6 ${K6_IMAGE}: ramp to ${VUS} users in ${RAMP} s, hold ${HOLD} s, down in ${RAMP_DOWN} s," \
  "plus ${LOGIN_RATE} login/s, on ${BASE_URL}"
k6_status=0
MSYS_NO_PATHCONV=1 docker run --rm -i --user "$(id -u):$(id -g)" \
  --add-host host.docker.internal:host-gateway \
  -v "${work}:/work" \
  -e BASE_URL="${BASE_URL}" -e ADMIN_PASSWORD -e DEMO_USER_PASSWORD \
  -e VUS="${VUS}" -e RAMP="${RAMP}" -e HOLD="${HOLD}" -e RAMP_DOWN="${RAMP_DOWN}" \
  -e LOGIN_RATE="${LOGIN_RATE}" -e RESULT_NAME="${name}" \
  -e TRAVELER_USER -e MANAGER_USER -e LOGIN_USER -e ADMIN_USER \
  "${K6_IMAGE}" run --quiet --out "json=/work/results/${name}.json.gz" /work/load.js \
  2>&1 | tee "${k6_log}" || k6_status=$?
# With pipefail the status is k6's (tee doesn't fail).

if grep -q 'LOGIN FAILED' "${k6_log}"; then
  echo >&2
  echo "STOPPED: a login in setup failed (see the LOGIN FAILED line above: role, user, status)." >&2
  echo "Check the password for that user and that the demo data exists (scripts/demo-data.sh)." >&2
  exit 3
fi
if [[ ! -s "${summary}" ]]; then
  echo "STOPPED: k6 wrote no summary (exit ${k6_status}). See its output above." >&2
  exit "${k6_status:-1}"
fi

{
  echo "# Load test: ${name}"
  echo
  echo "Date (UTC):   $(date -u '+%Y-%m-%d %H:%M:%S')"
  echo "Commit:       $(git rev-parse --short HEAD)$(git diff --quiet || echo ' (with local changes)')"
  echo "Target:       ${BASE_URL}"
  echo "Load:         ramp to ${VUS} virtual users in ${RAMP} s, hold ${HOLD} s, ramp down in ${RAMP_DOWN} s;"
  echo "              about 1 s between actions; plus ${LOGIN_RATE} login per second"
  echo "k6:           ${K6_IMAGE}, exit ${k6_status}"
  echo
  cat "${summary}"
} >"${out}"
rm -f "${summary}"

echo
echo "Saved: ${out} (raw: loadtest/results/${name}.json.gz, full summary: loadtest/results/${name}.summary.json)."
exit "${k6_status}"
