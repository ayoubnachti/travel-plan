#!/usr/bin/env bash
# Seeds demo data on the dev stack through the gateway: 2 travel managers, 4 travelers and
# 4 priced travels (2 past, 2 upcoming). Safe to re-run: existing users and travels are skipped.
#
# Needs: bash, curl, jq and GNU date (all but jq ship with Git Bash).
#   Windows: winget install jqlang.jq   (then open a new Git Bash)
# Env:
#   USER_ADMIN_PASSWORD  seeded admin password, from your dev .env
#   DEMO_USER_PASSWORD   password for the demo users, 12+ characters
#   API_BASE             optional, default http://127.0.0.1:8080
# Run:
#   USER_ADMIN_PASSWORD=... DEMO_USER_PASSWORD=... ./scripts/demo-data.sh
set -Eeuo pipefail

API_BASE="${API_BASE:-http://127.0.0.1:8080}"
API_BASE="${API_BASE%/}"

: "${USER_ADMIN_PASSWORD:?Export USER_ADMIN_PASSWORD from your dev .env first}"
: "${DEMO_USER_PASSWORD:?Set DEMO_USER_PASSWORD to a password of at least 12 characters}"

if [[ ${#DEMO_USER_PASSWORD} -lt 12 ]]; then
  echo "ERROR: DEMO_USER_PASSWORD must contain at least 12 characters." >&2
  exit 1
fi

command -v curl >/dev/null || { echo "ERROR: curl is required." >&2; exit 1; }
command -v jq >/dev/null || { echo "ERROR: jq is required." >&2; exit 1; }

HTTP_STATUS=""
HTTP_BODY=""

request() {
  local method="$1"
  local path="$2"
  local token="${3:-}"
  local data="${4:-}"
  local response
  local -a args=(-sS -X "$method" "${API_BASE}${path}")

  if [[ -n "$token" ]]; then
    args+=(-H "Authorization: Bearer $token")
  fi

  if [[ -n "$data" ]]; then
    # Body on stdin, not as an argument: Windows curl.exe mangles non-ASCII arguments (the em dash).
    args+=(-H "Content-Type: application/json" --data-binary @-)
  fi

  response="$(printf '%s' "$data" | curl "${args[@]}" -w $'\n%{http_code}')" || {
    echo "ERROR: Request failed: $method $path" >&2
    return 1
  }

  HTTP_STATUS="${response##*$'\n'}"
  HTTP_BODY="${response%$'\n'*}"

  if [[ ! "$HTTP_STATUS" =~ ^[0-9]{3}$ ]]; then
    echo "ERROR: Invalid HTTP response for $method $path" >&2
    return 1
  fi
}

expect_status() {
  local expected="$1"
  local description="$2"

  if [[ "$HTTP_STATUS" != "$expected" ]]; then
    echo "ERROR: $description returned HTTP $HTTP_STATUS (expected $expected)." >&2
    echo "$HTTP_BODY" | jq . 2>/dev/null || echo "$HTTP_BODY" >&2
    exit 1
  fi
}

login() {
  local username="$1"
  local password="$2"
  local payload

  payload="$(jq -n --arg username "$username" --arg password "$password" \
    '{username: $username, password: $password}')"

  request POST "/api/auth/login" "" "$payload"
  expect_status 200 "Login for $username"

  jq -er '.accessToken' <<<"$HTTP_BODY"
}

get_or_create_user() {
  local username="$1"
  local email="$2"
  local full_name="$3"
  local role="$4"
  local payload
  local id=""
  local page=0
  local total_pages=1

  while (( page < total_pages )); do
    request GET "/api/users?role=${role}&page=${page}&size=100" "$ADMIN_TOKEN"
    expect_status 200 "List users with role $role (page $page)"

    id="$(jq -r --arg username "$username" \
      '.content[] | select(.username == $username) | .id' \
      <<<"$HTTP_BODY" | head -n 1)"

    jq -e '.content | type == "array"' <<<"$HTTP_BODY" >/dev/null
    total_pages="$(jq -er '.totalPages' <<<"$HTTP_BODY")"

    if [[ -n "$id" ]]; then
      echo "EXISTS: $username ($role)" >&2
      printf '%s' "$id"
      return
    fi

    page=$((page + 1))
  done

  payload="$(jq -n \
    --arg username "$username" \
    --arg email "$email" \
    --arg fullName "$full_name" \
    --arg password "$DEMO_USER_PASSWORD" \
    --arg role "$role" \
    '{username: $username, email: $email, fullName: $fullName,
      password: $password, role: $role}')"

  request POST "/api/users" "$ADMIN_TOKEN" "$payload"
  expect_status 201 "Create user $username"

  id="$(jq -er '.id' <<<"$HTTP_BODY")"
  echo "CREATED: $username ($role)" >&2
  printf '%s' "$id"
}

create_travel_if_missing() {
  local manager_token="$1"
  local title="$2"
  local description="$3"
  local start_date="$4"
  local end_date="$5"
  local price="$6"
  local destination="$7"
  local payload
  local existing_id

  request GET "/api/travels" "$manager_token"
  expect_status 200 "List travels"

  existing_id="$(jq -r --arg title "$title" \
    '.[] | select(.title == $title) | .id' \
    <<<"$HTTP_BODY" | head -n 1)"

  if [[ -n "$existing_id" ]]; then
    echo "EXISTS: $title" >&2
    return
  fi

  payload="$(jq -n \
    --arg title "$title" \
    --arg description "$description" \
    --arg startDate "$start_date" \
    --arg endDate "$end_date" \
    --arg destination "$destination" \
    --argjson price "$price" \
    '{
      title: $title,
      description: $description,
      startDate: $startDate,
      endDate: $endDate,
      capacity: 12,
      price: $price,
      destinations: [{name: $destination}],
      activities: [{type: "Cultural", name: "Guided local tour"}],
      accommodations: [{type: "Hotel", name: "Demo hotel"}],
      transports: [{type: "Bus", name: "Group transfer"}]
    }')"

  request POST "/api/travels" "$manager_token" "$payload"
  expect_status 201 "Create travel $title"

  echo "CREATED: $title — €$price — $start_date" >&2
}

echo "Logging in as seeded ADMIN..."
ADMIN_TOKEN="$(login admin "$USER_ADMIN_PASSWORD")"

echo "Preparing demo users..."
MANAGER_ONE_ID="$(get_or_create_user \
  demo.manager.one demo.manager.one@example.test "Demo Manager One" TRAVEL_MANAGER)"
MANAGER_TWO_ID="$(get_or_create_user \
  demo.manager.two demo.manager.two@example.test "Demo Manager Two" TRAVEL_MANAGER)"

get_or_create_user demo.traveler.one demo.traveler.one@example.test \
  "Demo Traveler One" TRAVELER >/dev/null
get_or_create_user demo.traveler.two demo.traveler.two@example.test \
  "Demo Traveler Two" TRAVELER >/dev/null
get_or_create_user demo.traveler.three demo.traveler.three@example.test \
  "Demo Traveler Three" TRAVELER >/dev/null
get_or_create_user demo.traveler.four demo.traveler.four@example.test \
  "Demo Traveler Four" TRAVELER >/dev/null

echo "Logging in as demo managers..."
MANAGER_ONE_TOKEN="$(login demo.manager.one "$DEMO_USER_PASSWORD")"
MANAGER_TWO_TOKEN="$(login demo.manager.two "$DEMO_USER_PASSWORD")"

today="$(date -u +%F)"
past_start="$(date -u -d "$today - 30 days" +%F)"
past_end="$(date -u -d "$today - 26 days" +%F)"
future_one="$(date -u -d "$today + 30 days" +%F)"
future_one_end="$(date -u -d "$today + 35 days" +%F)"
future_two="$(date -u -d "$today + 60 days" +%F)"
future_two_end="$(date -u -d "$today + 65 days" +%F)"

echo "Creating priced demo travels..."
create_travel_if_missing "$MANAGER_ONE_TOKEN" \
  "Demo — Atlas Mountains (Past)" \
  "A completed demo trip through the Atlas Mountains." \
  "$past_start" "$past_end" 850 "Imlil, Morocco"

create_travel_if_missing "$MANAGER_ONE_TOKEN" \
  "Demo — Sahara Adventure (Upcoming)" \
  "An upcoming demo journey through the Sahara desert." \
  "$future_one" "$future_one_end" 1290 "Merzouga, Morocco"

create_travel_if_missing "$MANAGER_TWO_TOKEN" \
  "Demo — Fes Discovery (Past)" \
  "A completed demo cultural trip in the old city of Fes." \
  "$past_start" "$past_end" 450 "Fes, Morocco"

create_travel_if_missing "$MANAGER_TWO_TOKEN" \
  "Demo — Coastal Escape (Upcoming)" \
  "An upcoming demo trip along the Moroccan coast." \
  "$future_two" "$future_two_end" 990 "Essaouira, Morocco"

echo
echo "Demo data is ready."
echo "Managers: $MANAGER_ONE_ID, $MANAGER_TWO_ID"
echo "Travelers: 4"
echo "Travels: 2 past + 2 upcoming"
