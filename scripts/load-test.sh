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
# k6 on another host (K6_HOST), started from the laptop, so the laptop's connection is not measured:
#   K6_HOST=ubuntu@oci-demo BASE_URL=https://travel.ayoubnachti.dev scripts/load-test.sh server-before
#   - copies load.js to a temporary folder on that host over SSH, runs the same k6 image there with
#     sudo -n docker and --cpus 1 (it shares the server), copies the results back, then removes the
#     folder and the k6 container, also after a failure or Ctrl+C;
#   - the passwords go over SSH stdin and reach Docker by name: never on a command line, in a file
#     or in the output;
#   - in the middle of the hold it saves uptime, free -h and docker stats from that host to
#     loadtest/results/<name>-stats.txt;
#   - the results say where k6 ran and which commit /opt/travel-plan/src is on (sudo -n git).
#   Needs on that host: passwordless sudo, docker, mktemp, tar. BASE_URL must be set.
#
# Passwords:
#   Local gateway (the default BASE_URL): read from .env if not set (USER_ADMIN_PASSWORD and
#   DEMO_USER_PASSWORD), never printed. Not with K6_HOST.
#   Any other target, or K6_HOST: ADMIN_PASSWORD and DEMO_USER_PASSWORD must be set, or the script refuses.
#   Both go to Docker by name (-e NAME), so the values are never on a command line.
#
# Environment: BASE_URL (default http://host.docker.internal:8080 = the dev gateway seen from a
# container), VUS (50), RAMP (60 s), HOLD (180 s), RAMP_DOWN (30 s), LOGIN_RATE (1 per second),
# TRAVELER_USER, MANAGER_USER, LOGIN_USER (demo users from scripts/demo-data.sh), ADMIN_USER (admin),
# K6_HOST (ssh destination; empty = run k6 on this machine).
set -euo pipefail

K6_IMAGE="grafana/k6:2.4.0"
LOCAL_URL="http://host.docker.internal:8080"
SERVER_SRC="/opt/travel-plan/src"

name="${1:?usage: scripts/load-test.sh <name>}"
cd "$(dirname "$0")/.."

K6_HOST="${K6_HOST:-}"
if [[ -n "${K6_HOST}" && -z "${BASE_URL:-}" ]]; then
  echo "Refusing to start: with K6_HOST, set BASE_URL (for example https://travel.ayoubnachti.dev)." >&2
  exit 2
fi
BASE_URL="${BASE_URL:-${LOCAL_URL}}"

# Reads one value from .env without printing it.
from_env_file() {
  grep "^$1=" .env | head -n 1 | cut -d= -f2- || true
}

if [[ -z "${K6_HOST}" && "${BASE_URL}" == "${LOCAL_URL}" && -f .env ]]; then
  if [[ -z "${ADMIN_PASSWORD:-}" ]]; then ADMIN_PASSWORD="$(from_env_file USER_ADMIN_PASSWORD)"; fi
  if [[ -z "${DEMO_USER_PASSWORD:-}" ]]; then DEMO_USER_PASSWORD="$(from_env_file DEMO_USER_PASSWORD)"; fi
fi
missing=()
[[ -n "${ADMIN_PASSWORD:-}" ]] || missing+=(ADMIN_PASSWORD)
[[ -n "${DEMO_USER_PASSWORD:-}" ]] || missing+=(DEMO_USER_PASSWORD)
if ((${#missing[@]} > 0)); then
  if [[ -z "${K6_HOST}" && "${BASE_URL}" == "${LOCAL_URL}" ]]; then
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

if [[ -n "${K6_HOST}" ]]; then
  # Every value below goes into a command run by the remote shell: allow only plain characters.
  plain() { [[ "$2" =~ $3 ]] || { echo "Refusing to start: $1 has unexpected characters: $2" >&2; exit 2; }; }
  plain name "${name}" '^[A-Za-z0-9._-]+$'
  plain BASE_URL "${BASE_URL}" '^https?://[A-Za-z0-9.:/_-]+$'
  plain K6_HOST "${K6_HOST}" '^[A-Za-z0-9._@-]+$'
  for v in VUS RAMP HOLD RAMP_DOWN LOGIN_RATE; do plain "$v" "${!v}" '^[0-9]+$'; done
  for v in TRAVELER_USER MANAGER_USER LOGIN_USER ADMIN_USER; do
    [[ -z "${!v:-}" ]] || plain "$v" "${!v}" '^[A-Za-z0-9._@-]+$'
  done
fi

mkdir -p loadtest/results
out="loadtest/results/${name}.txt"
summary="loadtest/results/${name}.summary.txt"
stats="loadtest/results/${name}-stats.txt"
rm -f "${summary}"
k6_log="$(mktemp)"
remote_dir=""
container=""
stats_pid=""
run_pid=""

cleanup() {
  # A second Ctrl+C must not cut the cleanup short: k6 would keep running on the host.
  trap '' INT TERM
  [[ -z "${stats_pid}" ]] || kill "${stats_pid}" 2>/dev/null || true
  [[ -z "${run_pid}" ]] || kill "${run_pid}" 2>/dev/null || true
  if [[ -n "${remote_dir}" ]]; then
    # Stops k6 if it still runs (Ctrl+C), then removes the folder.
    if ssh -n "${K6_HOST}" "sudo -n docker rm -f ${container} >/dev/null 2>&1; rm -rf -- '${remote_dir}'"; then
      echo "Removed ${remote_dir} and the k6 container on ${K6_HOST}."
    else
      echo "WARNING: could not clean up on ${K6_HOST}: remove ${remote_dir} and container ${container} by hand." >&2
    fi
  fi
  rm -f "${k6_log}"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

echo "k6 ${K6_IMAGE}: ramp to ${VUS} users in ${RAMP} s, hold ${HOLD} s, down in ${RAMP_DOWN} s," \
  "plus ${LOGIN_RATE} login/s, on ${BASE_URL}${K6_HOST:+ (k6 on ${K6_HOST})}"
k6_status=0

if [[ -z "${K6_HOST}" ]]; then
  # Docker on Windows needs the Windows path of the folder (Git Bash: pwd -W).
  work="$(pwd -W 2>/dev/null || pwd)/loadtest"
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
else
  server_commit="$(ssh -n "${K6_HOST}" \
    "sudo -n git -c safe.directory=${SERVER_SRC} -C ${SERVER_SRC} rev-parse --short=12 HEAD" 2>/dev/null ||
    echo "unknown (sudo -n git failed)")"
  remote_dir="$(ssh -n "${K6_HOST}" 'mktemp -d /tmp/tp-load.XXXXXXXX')"
  if [[ ! "${remote_dir}" =~ ^/tmp/tp-load\.[A-Za-z0-9]+$ ]]; then
    echo "STOPPED: unexpected temporary folder from ${K6_HOST}: ${remote_dir}" >&2
    remote_dir=""
    exit 1
  fi
  container="tp-load-${name}-${remote_dir##*.}"
  ssh "${K6_HOST}" "mkdir '${remote_dir}/results' && cat > '${remote_dir}/load.js'" <loadtest/load.js
  echo "Copied load.js to ${K6_HOST}:${remote_dir}. Server checkout (${SERVER_SRC}): ${server_commit}."
  # Pull first, so the stats timer below starts with k6, not with a download.
  ssh -n "${K6_HOST}" "sudo -n docker pull -q ${K6_IMAGE}" >/dev/null

  user_env=""
  for v in TRAVELER_USER MANAGER_USER LOGIN_USER ADMIN_USER; do
    [[ -z "${!v:-}" ]] || user_env+=" -e ${v}=${!v}"
  done
  # The remote shell reads the two passwords from stdin, then sudo keeps only those two variables for
  # docker, which passes them by name. \$(id ...) is expanded on the remote host.
  remote_cmd="IFS= read -r ADMIN_PASSWORD && IFS= read -r DEMO_USER_PASSWORD \
&& export ADMIN_PASSWORD DEMO_USER_PASSWORD \
&& sudo -n --preserve-env=ADMIN_PASSWORD,DEMO_USER_PASSWORD docker run --rm --name ${container} --cpus 1 \
--user \$(id -u):\$(id -g) -v ${remote_dir}:/work \
-e BASE_URL=${BASE_URL} -e ADMIN_PASSWORD -e DEMO_USER_PASSWORD \
-e VUS=${VUS} -e RAMP=${RAMP} -e HOLD=${HOLD} -e RAMP_DOWN=${RAMP_DOWN} \
-e LOGIN_RATE=${LOGIN_RATE} -e RESULT_NAME=${name}${user_env} \
${K6_IMAGE} run --quiet --out json=/work/results/${name}.json.gz /work/load.js"

  # In the middle of the hold: host load, memory and container stats.
  (
    trap 'exit 0' TERM
    sleep $((RAMP + HOLD / 2)) &
    wait $!
    {
      echo "# Host stats: ${name}, k6 on ${K6_HOST}, middle of the hold"
      echo
      echo "Date (UTC): $(date -u '+%Y-%m-%d %H:%M:%S')"
      echo
      ssh -n "${K6_HOST}" 'uptime; echo; free -h; echo; sudo -n docker stats --no-stream'
    } >"${stats}" 2>&1
  ) &
  stats_pid=$!

  # Passwords: printf is a shell builtin (no process arguments), the pipe is ssh's stdin.
  # Run in the background and wait, so Ctrl+C reaches the trap at once.
  (printf '%s\n%s\n' "${ADMIN_PASSWORD}" "${DEMO_USER_PASSWORD}" | ssh "${K6_HOST}" "${remote_cmd}" 2>&1 |
    tee "${k6_log}") &
  run_pid=$!
  wait "${run_pid}" || k6_status=$?
  run_pid=""

  if kill -0 "${stats_pid}" 2>/dev/null; then
    kill "${stats_pid}" 2>/dev/null || true
    echo "k6 ended before the middle of the hold: no host stats." >"${stats}"
  fi
  wait "${stats_pid}" 2>/dev/null || true
  stats_pid=""

  # Results back: summary.txt, summary.json, json.gz.
  ssh -n "${K6_HOST}" "tar -C '${remote_dir}/results' -cf - ." | tar -C loadtest/results -xf - ||
    echo "WARNING: could not copy the results back from ${K6_HOST}:${remote_dir}/results." >&2
fi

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
  if [[ -n "${K6_HOST}" ]]; then
    echo "k6 ran on:    ${K6_HOST} (docker, --cpus 1)"
    echo "Server runs:  ${server_commit} (${SERVER_SRC})"
    echo "Host stats:   ${stats}"
  fi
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
