#!/usr/bin/env bash
# Failover load test (TP-28, docs/ops/failover.md): runs loadtest/failover.js in the k6
# container, runs a "kill" command in the middle of the run, then counts every answer by
# service, status and replica. The summary goes to loadtest/results/<name>.txt, the raw k6
# output next to it as <name>.json. Both are git-ignored: copy the numbers into docs/ops/failover.md.
#
# Usage:  scripts/failover-test.sh <name> [kill command]
#   scripts/failover-test.sh dev-kill-user "docker kill travel-plan-user-1"
#   BASE_URL=https://travel.ayoubnachti.dev ADMIN_PASSWORD=... \
#     scripts/failover-test.sh server-kill-gateway "ssh ubuntu@oci-demo docker kill travel-plan-gateway-1"
#
# Environment: ADMIN_PASSWORD (dev default: USER_ADMIN_PASSWORD from .env),
# BASE_URL (default http://host.docker.internal:8080 = the dev gateway seen from a container),
# DURATION (60s), KILL_AFTER (seconds, 15), VUS (6).
set -euo pipefail

K6_IMAGE="grafana/k6:2.4.0"

name="${1:?usage: scripts/failover-test.sh <name> [kill command]}"
kill_cmd="${2:-}"
cd "$(dirname "$0")/.."

BASE_URL="${BASE_URL:-http://host.docker.internal:8080}"
# The dev password from .env is only a default for the local gateway: on the server it gives a 401
# inside k6 and the run measures nothing.
if [[ -z "${ADMIN_PASSWORD:-}" ]]; then
  if [[ "${BASE_URL}" != "http://host.docker.internal:8080" || ! -f .env ]]; then
    echo "Set ADMIN_PASSWORD for ${BASE_URL} (server: secret/user/admin in Vault)." >&2
    exit 2
  fi
  ADMIN_PASSWORD="$(grep '^USER_ADMIN_PASSWORD=' .env | cut -d= -f2- || true)"
fi
: "${ADMIN_PASSWORD:?set ADMIN_PASSWORD (dev: USER_ADMIN_PASSWORD in .env)}"
# Passed to Docker by name (-e ADMIN_PASSWORD), so the value is never on a command line.
export ADMIN_PASSWORD
DURATION="${DURATION:-60s}"
KILL_AFTER="${KILL_AFTER:-15}"
VUS="${VUS:-6}"

mkdir -p loadtest/results
raw="loadtest/results/${name}.json"
out="loadtest/results/${name}.txt"
k6_log="$(mktemp)"
# Docker on Windows needs the Windows path of the folder (Git Bash: pwd -W).
work="$(pwd -W 2>/dev/null || pwd)/loadtest"

echo "k6 ${K6_IMAGE}: ${VUS} users for ${DURATION} on ${BASE_URL}"
MSYS_NO_PATHCONV=1 docker run --rm -i --user "$(id -u):$(id -g)" \
  --add-host host.docker.internal:host-gateway \
  -v "${work}:/work" \
  -e BASE_URL="${BASE_URL}" -e ADMIN_PASSWORD \
  -e DURATION="${DURATION}" -e VUS="${VUS}" \
  "${K6_IMAGE}" run --out "json=/work/results/${name}.json" /work/failover.js \
  >"${k6_log}" 2>&1 &
k6_pid=$!

kill_at="none"
if [[ -n "${kill_cmd}" ]]; then
  sleep "${KILL_AFTER}"
  kill_at="$(date -u +%H:%M:%S)"
  echo "${kill_at} UTC: ${kill_cmd}"
  bash -c "${kill_cmd}" || echo "WARNING: the kill command failed (exit $?)" >&2
fi

k6_status=0
wait "${k6_pid}" || k6_status=$?

# One line per answer: api, status, replica (tags of the "answers" counter).
breakdown() {
  awk '
    function tag(k) {
      if (match($0, "\"" k "\":\"[^\"]*\"")) {
        return substr($0, RSTART + length(k) + 4, RLENGTH - length(k) - 5)
      }
      return "-"
    }
    /"type":"Point"/ && /"metric":"answers"/ { print tag("api"), tag("status"), tag("instance") }
  ' "${raw}"
}

{
  echo "# Failover test: ${name}"
  echo
  echo "Date (UTC):   $(date -u '+%Y-%m-%d %H:%M:%S')"
  echo "Commit:       $(git rev-parse --short HEAD)$(git diff --quiet || echo ' (with local changes)')"
  echo "Target:       ${BASE_URL}"
  echo "Load:         ${VUS} virtual users for ${DURATION}, each looping over 5 GETs (one per service)"
  echo "Kill:         ${kill_cmd:-none} (at ${kill_at} UTC, ${KILL_AFTER} s after the start)"
  echo
  echo "## Answers by service, status, replica"
  echo
  breakdown | sort | uniq -c | sort -k2,2 -k3,3 -k1,1nr
  echo
  echo "## Answers that were not 200 (time UTC, service, status)"
  echo
  awk '
    /"type":"Point"/ && /"metric":"answers"/ && !/"status":"200"/ {
      match($0, /"time":"[^"]*"/); t = substr($0, RSTART + 8, RLENGTH - 9); sub(/^[^T]*T/, "", t)
      match($0, /"api":"[^"]*"/); a = substr($0, RSTART + 7, RLENGTH - 8)
      match($0, /"status":"[^"]*"/); s = substr($0, RSTART + 10, RLENGTH - 11)
      print t, a, s
    }
  ' "${raw}" | head -n 50
  echo
  echo "## k6 summary"
  echo
  sed -n '/THRESHOLDS/,$p' "${k6_log}"
} >"${out}"

# grep -c reads to the end. grep -q would stop at the first line, awk would then fail on the closed
# pipe, and pipefail would turn that into a false warning.
if ! breakdown | grep -c . >/dev/null; then
  echo "WARNING: no 'answers' samples found in ${raw}: check the k6 output below." >&2
  cat "${k6_log}" >&2
fi
rm -f "${k6_log}"

cat "${out}"
echo
echo "Saved: ${out} (raw: ${raw}). Not committed: put the numbers in docs/ops/failover.md."
[[ -n "${kill_cmd}" ]] && echo "Bring the killed container back (dev: dc start <service>)."
exit "${k6_status}"
