#!/usr/bin/env bash
# Seeds demo data on the dev stack through the gateway: 2 travel managers, 4 travelers,
# 5 priced travels (2 past, 2 upcoming, 1 starting in 2 days) and their bookings:
#
#   Atlas Mountains (past)      confirmed and marked paid: travelers one, two, three
#   Fes Discovery (past)        confirmed and marked paid: travelers one, four
#   Sahara Adventure (upcoming) confirmed: travelers one, two   cancelled: traveler three
#   Coastal Escape (upcoming)   confirmed: traveler four
#   Last Minute (in 2 days)     confirmed: traveler four
#
# Every booking is added by the admin. Since TP-105 (L7) a traveler can't subscribe to a paid
# travel without paying, and a script can't pay: a person approves each payment at PayPal. The
# admin's "add a traveler" needs no payment (docs/contracts.md section 4). Traveler three is
# added by the admin, then cancels with their own token.
#
# Past trips: the API refuses a booking on a travel that has started. So when a past travel
# misses a booking, the script moves its dates to the future, adds the travelers as admin, then
# puts the past dates back. A trap puts them back also when a step fails in between.
# Then their bookings are marked paid straight in booking_db, so the income statistics (L10)
# have data: the travel's price, PAYPAL or CARD (always the same for one traveler), and a
# booking date before the trip (Fes: 20 days before it starts, Atlas: 50, so the income falls
# in two months). Only on a local stack (API_BASE on 127.0.0.1 or localhost) with the postgres
# container up; otherwise this step is skipped and the rest needs no Docker.
# Last Minute always starts today + 2 days: a later run moves its dates back (UPDATED). It shows
# the 3-day rule: traveler one can't subscribe, traveler four can't cancel (both 409).
#
# Safe to re-run: existing users, travels and bookings are skipped (EXISTS lines), and paid
# bookings are not changed again.
#
# A real payment: README.md, "Try a payment".
#
# Needs: bash, curl, jq and GNU date (all but jq ship with Git Bash); docker for the paid step.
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
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

: "${USER_ADMIN_PASSWORD:?Export USER_ADMIN_PASSWORD from your dev .env first}"
: "${DEMO_USER_PASSWORD:?Set DEMO_USER_PASSWORD to a password of at least 12 characters}"

if [[ ${#DEMO_USER_PASSWORD} -lt 12 ]]; then
  echo "ERROR: DEMO_USER_PASSWORD must contain at least 12 characters." >&2
  exit 1
fi

command -v curl >/dev/null || { echo "ERROR: curl is required." >&2; exit 1; }
command -v jq >/dev/null || { echo "ERROR: jq is required." >&2; exit 1; }

# jq on Windows ends its lines with CRLF: strip the CR so ids and dates compare in bash.
# With pipefail, jq's own exit status (jq -e) is kept.
jq() {
  command jq "$@" | tr -d '\r'
}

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

# Prints the id of the travel with this title, or nothing.
find_travel_id() {
  local title="$1"

  request GET "/api/travels" "$ADMIN_TOKEN"
  expect_status 200 "List travels"

  jq -r --arg title "$title" '.[] | select(.title == $title) | .id' \
    <<<"$HTTP_BODY" | head -n 1
}

# Creates the travel as its manager and prints its id.
create_travel() {
  local manager_token="$1"
  local title="$2"
  local description="$3"
  local start_date="$4"
  local end_date="$5"
  local price="$6"
  local destination="$7"
  local activity_type="${8:-Cultural}"
  local activity_name="${9:-Guided local tour}"
  local accommodation_type="${10:-Hotel}"
  local accommodation_name="${11:-Demo hotel}"
  local payload

  payload="$(jq -n \
    --arg title "$title" \
    --arg description "$description" \
    --arg startDate "$start_date" \
    --arg endDate "$end_date" \
    --arg destination "$destination" \
    --arg activityType "$activity_type" \
    --arg activityName "$activity_name" \
    --arg accommodationType "$accommodation_type" \
    --arg accommodationName "$accommodation_name" \
    --argjson price "$price" \
    '{
      title: $title,
      description: $description,
      startDate: $startDate,
      endDate: $endDate,
      capacity: 12,
      price: $price,
      destinations: [{name: $destination}],
      activities: [{type: $activityType, name: $activityName}],
      accommodations: [{type: $accommodationType, name: $accommodationName}],
      transports: [{type: "Bus", name: "Group transfer"}]
    }')"

  request POST "/api/travels" "$manager_token" "$payload"
  expect_status 201 "Create travel $title"

  echo "CREATED: $title — €$price — $start_date" >&2
  jq -er '.id' <<<"$HTTP_BODY"
}

put_travel_recommendation_fields() {
  local travel_id="$1" destination="$2" activity_type="$3" activity_name="$4"
  local accommodation_type="$5" accommodation_name="$6" payload

  fetch_travel "$travel_id" || return 1
  if jq -e --arg destination "$destination" --arg activityType "$activity_type" \
    --arg activityName "$activity_name" --arg accommodationType "$accommodation_type" \
    --arg accommodationName "$accommodation_name" \
    '.destinations[0].name == $destination and .activities[0].type == $activityType
      and .activities[0].name == $activityName and .accommodations[0].type == $accommodationType
      and .accommodations[0].name == $accommodationName' <<<"$HTTP_BODY" >/dev/null; then
    return 0
  fi

  payload="$(jq --arg destination "$destination" --arg activityType "$activity_type" \
    --arg activityName "$activity_name" --arg accommodationType "$accommodation_type" \
    --arg accommodationName "$accommodation_name" '{
      title, description, startDate, endDate, capacity, price, managerId, version,
      destinations: [{name: $destination}], activities: [{type: $activityType, name: $activityName}],
      accommodations: [{type: $accommodationType, name: $accommodationName}],
      transports: [.transports[] | {type, name}]
    }' <<<"$HTTP_BODY")" || return 1
  request PUT "/api/travels/${travel_id}" "$ADMIN_TOKEN" "$payload" || return 1
  if [[ "$HTTP_STATUS" != 200 ]]; then
    echo "ERROR: Update recommendation fields of travel $travel_id returned HTTP $HTTP_STATUS (expected 200)." >&2
    return 1
  fi
}

# Prints the travel's id, creating it if it is missing.
get_or_create_travel() {
  local id

  id="$(find_travel_id "$2")"
  if [[ -n "$id" ]]; then
    echo "EXISTS: $2" >&2
    printf '%s' "$id"
    return
  fi

  create_travel "$@"
}

# Reads one travel into HTTP_BODY. Returns 1 instead of exiting: the trap uses it too.
fetch_travel() {
  local travel_id="$1"

  request GET "/api/travels/${travel_id}" "$ADMIN_TOKEN" || return 1
  if [[ "$HTTP_STATUS" != 200 ]]; then
    echo "ERROR: Read travel $travel_id returned HTTP $HTTP_STATUS (expected 200)." >&2
    return 1
  fi
}

# Changes only the dates of a travel, as admin, with its current version. Returns 1 instead of
# exiting, so the trap can retry it.
put_travel_dates() {
  local travel_id="$1"
  local start_date="$2"
  local end_date="$3"
  local payload

  fetch_travel "$travel_id" || return 1

  payload="$(jq --arg startDate "$start_date" --arg endDate "$end_date" '{
      title, description, startDate: $startDate, endDate: $endDate, capacity, price,
      managerId, version,
      destinations: [.destinations[] | {name}],
      activities: [.activities[] | {type, name}],
      accommodations: [.accommodations[] | {type, name}],
      transports: [.transports[] | {type, name}]
    }' <<<"$HTTP_BODY")" || return 1

  request PUT "/api/travels/${travel_id}" "$ADMIN_TOKEN" "$payload" || return 1
  if [[ "$HTTP_STATUS" != 200 ]]; then
    echo "ERROR: Change dates of travel $travel_id returned HTTP $HTTP_STATUS (expected 200)." >&2
    return 1
  fi
}

# Set while a past travel has future dates. The EXIT trap puts the past dates back.
RESTORE_ID=""
RESTORE_TITLE=""
RESTORE_START=""
RESTORE_END=""

restore_past_dates() {
  local attempt

  for attempt in 1 2 3; do
    if put_travel_dates "$RESTORE_ID" "$RESTORE_START" "$RESTORE_END"; then
      echo "Past dates of $RESTORE_TITLE are back: $RESTORE_START to $RESTORE_END." >&2
      RESTORE_ID=""
      return 0
    fi
    echo "Putting back the past dates of $RESTORE_TITLE failed (attempt $attempt of 3)." >&2
    sleep 2
  done

  echo "ERROR: $RESTORE_TITLE (travel $RESTORE_ID) still has future dates." >&2
  echo "       Set them back to $RESTORE_START to $RESTORE_END, or run this script again." >&2
  return 1
}

on_exit() {
  local status=$?

  if [[ -n "$RESTORE_ID" ]]; then
    echo "Stopped while $RESTORE_TITLE had future dates: putting the past dates back..." >&2
    restore_past_dates || status=1
  fi

  exit "$status"
}

trap on_exit EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Prints the user ids with an active booking (PENDING or CONFIRMED) on the travel.
active_booking_users() {
  local travel_id="$1"

  request GET "/api/bookings?travelId=${travel_id}" "$ADMIN_TOKEN"
  expect_status 200 "List bookings of travel $travel_id"

  jq -r '.[] | select(.status == "PENDING" or .status == "CONFIRMED") | .userId' <<<"$HTTP_BODY"
}

add_booking_as_admin() {
  local travel_id="$1"
  local title="$2"
  local username="$3"
  local user_id="$4"
  local payload

  payload="$(jq -n --arg travelId "$travel_id" --arg userId "$user_id" \
    '{travelId: $travelId, userId: $userId}')"

  request POST "/api/bookings" "$ADMIN_TOKEN" "$payload"
  expect_status 201 "Add $username to $title"

  echo "CREATED: booking $username on $title (added by admin)" >&2
}

# A past travel: adds the missing travelers as admin. The API refuses a booking on a travel that
# has started, so the travel gets future dates while they are added, then its past dates back.
# Arguments after the title: username=userId pairs.
ensure_past_bookings() {
  local travel_id="$1"
  local title="$2"
  shift 2
  local active
  local entry
  local start_date
  local end_date
  local days
  local -a missing=()

  active="$(active_booking_users "$travel_id")"

  for entry in "$@"; do
    if grep -qxF "${entry#*=}" <<<"$active"; then
      echo "EXISTS: booking ${entry%%=*} on $title" >&2
    else
      missing+=("$entry")
    fi
  done

  (( ${#missing[@]} > 0 )) || return 0

  fetch_travel "$travel_id" || exit 1
  start_date="$(jq -er '.startDate' <<<"$HTTP_BODY")"
  end_date="$(jq -er '.endDate' <<<"$HTTP_BODY")"
  days=$(( ($(date -u -d "$end_date" +%s) - $(date -u -d "$start_date" +%s)) / 86400 ))

  echo "Moving $title to the future while its travelers are added..."
  RESTORE_ID="$travel_id"
  RESTORE_TITLE="$title"
  RESTORE_START="$start_date"
  RESTORE_END="$end_date"
  put_travel_dates "$travel_id" "$(date -u -d "$today + 10 days" +%F)" \
    "$(date -u -d "$today + $((10 + days)) days" +%F)" || exit 1

  for entry in "${missing[@]}"; do
    add_booking_as_admin "$travel_id" "$title" "${entry%%=*}" "${entry#*=}"
  done

  restore_past_dates || exit 1
}

# A past travel that a killed run left with future dates gets past dates again.
ensure_in_past() {
  local travel_id="$1"
  local title="$2"
  local start_date

  fetch_travel "$travel_id" || exit 1
  start_date="$(jq -er '.startDate' <<<"$HTTP_BODY")"

  if [[ ! "$start_date" < "$today" ]]; then
    put_travel_dates "$travel_id" "$past_start" "$past_end" || exit 1
    echo "UPDATED: $title back in the past — $past_start" >&2
  fi
}

# Adds the traveler as admin, unless they already have an active booking there. A traveler
# can't subscribe to a paid travel without paying; the admin's add needs no payment.
add_if_missing() {
  local travel_id="$1"
  local title="$2"
  local username="$3"
  local user_id="$4"

  if grep -qxF "$user_id" <<<"$(active_booking_users "$travel_id")"; then
    echo "EXISTS: booking $username on $title" >&2
    return
  fi

  add_booking_as_admin "$travel_id" "$title" "$username" "$user_id"
}

# One cancelled booking for the traveler: the admin adds them, then they cancel with their own
# token. A later run doesn't add them again.
ensure_cancelled_booking() {
  local token="$1"
  local username="$2"
  local user_id="$3"
  local travel_id="$4"
  local title="$5"
  local active_id

  request GET "/api/bookings/me" "$token"
  expect_status 200 "My trips of $username"

  active_id="$(jq -r --arg travelId "$travel_id" \
    '.[] | select(.travelId == $travelId and (.status == "PENDING" or .status == "CONFIRMED")) | .id' \
    <<<"$HTTP_BODY" | head -n 1)"

  if [[ -z "$active_id" ]]; then
    if jq -e --arg travelId "$travel_id" \
      'any(.[]; .travelId == $travelId and .status == "CANCELLED")' <<<"$HTTP_BODY" >/dev/null; then
      echo "EXISTS: cancelled booking $username on $title" >&2
      return
    fi

    add_booking_as_admin "$travel_id" "$title" "$username" "$user_id"
    active_id="$(jq -er '.id' <<<"$HTTP_BODY")"
  fi

  request DELETE "/api/bookings/${active_id}" "$token"
  expect_status 204 "Cancel booking of $username on $title"

  echo "CREATED: cancelled booking $username on $title" >&2
}

# booking keeps a copy of each travel, filled from travel.saved. Waits until each traveler's own
# My trips shows the past dates of their past travels, at most 30 seconds per traveler.
# $1 token, $2 username, $3 JSON object {travelId: expected startDate}.
wait_for_trip_dates() {
  local token="$1"
  local username="$2"
  local expected="$3"
  local waited=0

  while :; do
    request GET "/api/bookings/me" "$token"
    expect_status 200 "My trips of $username"

    if jq -e --argjson expected "$expected"       '[.[] | select($expected[.travelId] != null)
            | select(.travel != null and .travel.startDate == $expected[.travelId])
            | .travelId] | unique | length == ($expected | length)' <<<"$HTTP_BODY" >/dev/null; then
      return
    fi

    if (( waited >= 30 )); then
      echo "ERROR: After 30 s, booking still doesn't show the past dates in My trips of" >&2
      echo "       $username. Check the booking.travel-saved queue and its DLQ," >&2
      echo "       or resend the travels with POST /api/travels/republish." >&2
      exit 1
    fi

    sleep 2
    waited=$((waited + 2))
  done
}

wait_for_past_dates() {
  echo "Waiting until booking shows the past dates..."
  # Traveler one has Atlas and Fes; only traveler four has Chefchaouen.
  wait_for_trip_dates "$TRAVELER_ONE_TOKEN" demo.traveler.one     "$(jq -n --arg atlas "$ATLAS_ID" --arg atlasStart "$ATLAS_START"       --arg fes "$FES_ID" --arg fesStart "$FES_START"       '{($atlas): $atlasStart, ($fes): $fesStart}')"
  wait_for_trip_dates "$TRAVELER_FOUR_TOKEN" demo.traveler.four     "$(jq -n --arg chef "$CHEFCHAUEN_ID" --arg chefStart "$CHEFCHAUEN_START"       '{($chef): $chefStart}')"
}

rate_if_missing() {
  local token="$1" travel_id="$2" title="$3" rating="${4:-5}" payload
  payload="$(jq -n --arg travelId "$travel_id" --argjson rating "$rating" \
    '{travelId: $travelId, rating: $rating, comment: "Demo feedback"}')"
  request POST /api/feedback "$token" "$payload"
  if [[ "$HTTP_STATUS" == 201 ]]; then
    echo "CREATED: rating for $title" >&2
  elif [[ "$HTTP_STATUS" == 409 ]]; then
    echo "EXISTS: rating for $title" >&2
  else
    expect_status 201 "Rate $title"
  fi
}

report_if_missing() {
  local token="$1" target_type="$2" target_id="$3" reason="$4" payload
  payload="$(jq -n --arg targetType "$target_type" --arg targetId "$target_id" --arg reason "$reason" \
    '{targetType: $targetType, targetId: $targetId, reason: $reason}')"
  request POST /api/reports "$token" "$payload"
  if [[ "$HTTP_STATUS" == 201 ]]; then
    echo "CREATED: report for $target_type $target_id" >&2
  elif [[ "$HTTP_STATUS" == 409 ]]; then
    echo "EXISTS: report for $target_type $target_id" >&2
  else
    expect_status 201 "Report $target_type $target_id"
  fi
}

compose() {
  docker compose -f "$REPO_ROOT/compose.yaml" -f "$REPO_ROOT/compose.dev.yaml" "$@"
}

# The paid step writes to booking_db through the postgres container: only on a local stack.
# Prints one SKIPPED line and returns 1 when it can't run.
local_postgres_ready() {
  local host="${API_BASE#*://}"
  host="${host%%[:/]*}"

  if [[ "$host" != "127.0.0.1" && "$host" != "localhost" ]]; then
    echo "SKIPPED: past bookings not marked paid: API_BASE ($API_BASE) is not a local stack." >&2
    return 1
  fi
  if ! command -v docker >/dev/null; then
    echo "SKIPPED: past bookings not marked paid: docker is not installed." >&2
    return 1
  fi
  if ! compose exec -T postgres pg_isready -q -h 127.0.0.1 -U postgres -d booking_db \
    >/dev/null 2>&1; then
    echo "SKIPPED: past bookings not marked paid: the postgres container does not answer." >&2
    return 1
  fi
}

# Marks the demo travelers' bookings on a past travel as paid, straight in booking_db: the
# travel's price, PAYPAL or CARD by traveler, and a booking date $3 days before the trip (today
# it is after the trip, because the bookings are added late). payment_id stays null: there is no
# real payment behind it, and we don't invent one. Only CONFIRMED bookings with nothing paid and
# no payment change, so a second run changes nothing. Values go in as psql variables; psql
# replaces :'name' only in SQL it reads from stdin or a file, not in -c.
mark_past_bookings_paid() {
  local travel_id="$1"
  local title="$2"
  local days_before="$3"
  local price
  local start_date
  local count

  fetch_travel "$travel_id" || exit 1
  price="$(jq -er '.price' <<<"$HTTP_BODY")"
  start_date="$(jq -er '.startDate' <<<"$HTTP_BODY")"

  count="$(compose exec -T postgres psql -X -q -t -A -v ON_ERROR_STOP=1 -U postgres -d booking_db \
    -v travel_id="$travel_id" -v price="$price" -v start_date="$start_date" \
    -v days_before="$days_before" -v paypal_users="$PAYPAL_USERS" -v card_users="$CARD_USERS" \
    <<'SQL' | tr -d '\r'
WITH paid AS (
    UPDATE bookings
       SET amount_paid = :'price'::numeric,
           paid_with   = CASE WHEN user_id = ANY (:'paypal_users'::uuid[]) THEN 'PAYPAL' ELSE 'CARD' END,
           created_at  = (:'start_date'::date - :'days_before'::integer)::timestamp AT TIME ZONE 'UTC'
     WHERE travel_id = :'travel_id'::uuid
       AND (user_id = ANY (:'paypal_users'::uuid[]) OR user_id = ANY (:'card_users'::uuid[]))
       AND status = 'CONFIRMED'
       AND amount_paid = 0
       AND payment_id IS NULL
    RETURNING 1
)
SELECT count(*) FROM paid;
SQL
  )" || { echo "ERROR: Marking the bookings on $title as paid failed." >&2; exit 1; }

  if [[ "$count" == "0" ]]; then
    echo "EXISTS: past bookings on $title already marked paid" >&2
  else
    echo "UPDATED: $count bookings on $title marked paid (€$price, booked $days_before days before)" >&2
  fi
}

echo "Logging in as seeded ADMIN..."
ADMIN_TOKEN="$(login admin "$USER_ADMIN_PASSWORD")"

echo "Preparing demo users..."
MANAGER_ONE_ID="$(get_or_create_user \
  demo.manager.one demo.manager.one@example.test "Demo Manager One" TRAVEL_MANAGER)"
MANAGER_TWO_ID="$(get_or_create_user \
  demo.manager.two demo.manager.two@example.test "Demo Manager Two" TRAVEL_MANAGER)"

TRAVELER_ONE_ID="$(get_or_create_user demo.traveler.one demo.traveler.one@example.test \
  "Demo Traveler One" TRAVELER)"
TRAVELER_TWO_ID="$(get_or_create_user demo.traveler.two demo.traveler.two@example.test \
  "Demo Traveler Two" TRAVELER)"
TRAVELER_THREE_ID="$(get_or_create_user demo.traveler.three demo.traveler.three@example.test \
  "Demo Traveler Three" TRAVELER)"
TRAVELER_FOUR_ID="$(get_or_create_user demo.traveler.four demo.traveler.four@example.test \
  "Demo Traveler Four" TRAVELER)"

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
last_minute="$(date -u -d "$today + 2 days" +%F)"
last_minute_end="$(date -u -d "$today + 4 days" +%F)"

LAST_MINUTE_TITLE="Demo — Last Minute"

echo "Creating priced demo travels..."
ATLAS_ID="$(get_or_create_travel "$MANAGER_ONE_TOKEN" \
  "Demo — Atlas Mountains (Past)" \
  "A completed demo trip through the Atlas Mountains." \
  "$past_start" "$past_end" 850 "Imlil, Morocco" Hiking "Ridge trek" Camp "Mountain guesthouse")"

SAHARA_ID="$(get_or_create_travel "$MANAGER_ONE_TOKEN" \
  "Demo — Sahara Adventure (Upcoming)" \
  "An upcoming demo journey through the Sahara desert." \
  "$future_one" "$future_one_end" 1290 "Merzouga, Morocco" Hiking "Dune walk" Camp "Erg Chebbi camp")"

FES_ID="$(get_or_create_travel "$MANAGER_TWO_TOKEN" \
  "Demo — Fes Discovery (Past)" \
  "A completed demo cultural trip in the old city of Fes." \
  "$past_start" "$past_end" 450 "Fes, Morocco" Cultural "Medina history walk" Riad "Old medina riad")"

COASTAL_ID="$(get_or_create_travel "$MANAGER_TWO_TOKEN" \
  "Demo — Coastal Escape (Upcoming)" \
  "An upcoming demo trip along the Moroccan coast." \
  "$future_two" "$future_two_end" 990 "Essaouira, Morocco" Hiking "Dune walk" Guesthouse "Ocean house")"

CHEFCHAUEN_ID="$(get_or_create_travel "$MANAGER_TWO_TOKEN" \
  "Demo — Chefchaouen Discovery (Past)" \
  "A completed demo walk through Chefchaouen's blue medina." \
  "$past_start" "$past_end" 380 "Chefchaouen, Morocco" Walking "Blue medina walk" Riad "Blue medina riad")"

put_travel_recommendation_fields "$ATLAS_ID" "Imlil, Morocco" Hiking "Ridge trek" Camp "Mountain guesthouse" || exit 1
put_travel_recommendation_fields "$SAHARA_ID" "Merzouga, Morocco" Hiking "Dune walk" Camp "Erg Chebbi camp" || exit 1
put_travel_recommendation_fields "$FES_ID" "Fes, Morocco" Cultural "Medina history walk" Riad "Old medina riad" || exit 1
put_travel_recommendation_fields "$COASTAL_ID" "Essaouira, Morocco" Hiking "Dune walk" Guesthouse "Ocean house" || exit 1
put_travel_recommendation_fields "$CHEFCHAUEN_ID" "Chefchaouen, Morocco" Walking "Blue medina walk" Riad "Blue medina riad" || exit 1

LAST_MINUTE_ID="$(find_travel_id "$LAST_MINUTE_TITLE")"
if [[ -z "$LAST_MINUTE_ID" ]]; then
  LAST_MINUTE_ID="$(create_travel "$MANAGER_ONE_TOKEN" "$LAST_MINUTE_TITLE" \
    "A demo trip that starts in 2 days: too late to subscribe or cancel." \
    "$last_minute" "$last_minute_end" 300 "Chefchaouen, Morocco" Cultural "Medina history walk" Riad "Old medina riad")"
else
  # Its dates drift as days pass: put them back to today + 2 days. This runs before traveler
  # four is added below, so a travel that has started gets future dates first.
  fetch_travel "$LAST_MINUTE_ID" || exit 1
  if [[ "$(jq -r '.startDate + " " + .endDate' <<<"$HTTP_BODY")" \
    == "$last_minute $last_minute_end" ]]; then
    echo "EXISTS: $LAST_MINUTE_TITLE" >&2
  else
    put_travel_dates "$LAST_MINUTE_ID" "$last_minute" "$last_minute_end" || exit 1
    echo "UPDATED: $LAST_MINUTE_TITLE — $last_minute to $last_minute_end" >&2
  fi
fi
put_travel_recommendation_fields "$LAST_MINUTE_ID" "Chefchaouen, Morocco" Cultural "Medina history walk" Riad "Old medina riad" || exit 1

ensure_in_past "$ATLAS_ID" "Demo — Atlas Mountains (Past)"
ensure_in_past "$FES_ID" "Demo — Fes Discovery (Past)"
ensure_in_past "$CHEFCHAUEN_ID" "Demo — Chefchaouen Discovery (Past)"

echo "Logging in as demo travelers..."
TRAVELER_ONE_TOKEN="$(login demo.traveler.one "$DEMO_USER_PASSWORD")"
TRAVELER_TWO_TOKEN="$(login demo.traveler.two "$DEMO_USER_PASSWORD")"
TRAVELER_THREE_TOKEN="$(login demo.traveler.three "$DEMO_USER_PASSWORD")"
TRAVELER_FOUR_TOKEN="$(login demo.traveler.four "$DEMO_USER_PASSWORD")"

echo "Adding travelers to upcoming travels as admin (a script can't pay at PayPal)..."
add_if_missing "$SAHARA_ID" "Demo — Sahara Adventure (Upcoming)" \
  demo.traveler.one "$TRAVELER_ONE_ID"
add_if_missing "$SAHARA_ID" "Demo — Sahara Adventure (Upcoming)" \
  demo.traveler.two "$TRAVELER_TWO_ID"
ensure_cancelled_booking "$TRAVELER_THREE_TOKEN" demo.traveler.three "$TRAVELER_THREE_ID" \
  "$SAHARA_ID" "Demo — Sahara Adventure (Upcoming)"
add_if_missing "$COASTAL_ID" "Demo — Coastal Escape (Upcoming)" \
  demo.traveler.four "$TRAVELER_FOUR_ID"

echo "Adding travelers to Last Minute as admin (the 3-day rule doesn't apply to the admin)..."
add_if_missing "$LAST_MINUTE_ID" "$LAST_MINUTE_TITLE" demo.traveler.four "$TRAVELER_FOUR_ID"

echo "Adding travelers to past travels as admin..."
ensure_past_bookings "$ATLAS_ID" "Demo — Atlas Mountains (Past)" \
  "demo.traveler.one=$TRAVELER_ONE_ID" \
  "demo.traveler.two=$TRAVELER_TWO_ID" \
  "demo.traveler.three=$TRAVELER_THREE_ID"
ensure_past_bookings "$FES_ID" "Demo — Fes Discovery (Past)" \
  "demo.traveler.one=$TRAVELER_ONE_ID" \
  "demo.traveler.four=$TRAVELER_FOUR_ID"
ensure_past_bookings "$CHEFCHAUEN_ID" "Demo — Chefchaouen Discovery (Past)" \
  "demo.traveler.four=$TRAVELER_FOUR_ID"

fetch_travel "$ATLAS_ID" || exit 1
ATLAS_START="$(jq -er '.startDate' <<<"$HTTP_BODY")"
fetch_travel "$FES_ID" || exit 1
FES_START="$(jq -er '.startDate' <<<"$HTTP_BODY")"
fetch_travel "$CHEFCHAUEN_ID" || exit 1
CHEFCHAUEN_START="$(jq -er '.startDate' <<<"$HTTP_BODY")"
wait_for_past_dates
rate_if_missing "$TRAVELER_ONE_TOKEN" "$ATLAS_ID" "Demo — Atlas Mountains (Past)"
rate_if_missing "$TRAVELER_FOUR_TOKEN" "$FES_ID" "Demo — Fes Discovery (Past)"
rate_if_missing "$TRAVELER_FOUR_TOKEN" "$CHEFCHAUEN_ID" "Demo — Chefchaouen Discovery (Past)" 2
report_if_missing "$TRAVELER_ONE_TOKEN" MANAGER "$MANAGER_ONE_ID" "Demo report for the manager"
report_if_missing "$TRAVELER_TWO_TOKEN" TRAVEL "$ATLAS_ID" "Demo report for the travel"

echo "Republishing travel, booking, cancellation and feedback events..."
request POST "/api/travels/republish" "$ADMIN_TOKEN"
expect_status 202 "Republish travel events"
request POST "/api/bookings/republish" "$ADMIN_TOKEN"
expect_status 202 "Republish booking and feedback events"

# The two histories differ on purpose (docs/recommendations.md, "Demo data"):
# - traveler one booked Fes: Last Minute has the same activity and riad (2 shared nodes, 1.2).
#   Coastal Escape shares only "Hiking: Dune walk" with Sahara, which one booked (0.6).
# - traveler four booked Coastal Escape (activity "Hiking: Dune walk"): Sahara has the same activity.
# So each one's first suggestion is a different travel, with a reason that comes from the graph.
echo "Waiting for personalized recommendations..."
ONE_FIRST=""
FOUR_FIRST=""
# Prints "<title> | <reason>; <reason>" for the first suggestion, or nothing when it has no reason.
first_recommendation() {
  local token="$1"
  request GET "/api/recommendations" "$token"
  [[ "$HTTP_STATUS" == 200 ]] || return 0
  jq -r '.[0] // empty | select((.reasons | length) > 0) | .title + " | " + (.reasons | join("; "))'     <<<"$HTTP_BODY"
}
for _ in $(seq 1 30); do
  ONE_FIRST="$(first_recommendation "$TRAVELER_ONE_TOKEN")"
  FOUR_FIRST="$(first_recommendation "$TRAVELER_FOUR_TOKEN")"
  if [[ -n "$ONE_FIRST" && -n "$FOUR_FIRST" && "${ONE_FIRST%% | *}" != "${FOUR_FIRST%% | *}" ]]; then
    break
  fi
  sleep 2
done

echo "First suggestion for demo.traveler.one:  ${ONE_FIRST:-none with a reason}"
echo "First suggestion for demo.traveler.four: ${FOUR_FIRST:-none with a reason}"
if [[ -z "$ONE_FIRST" || -z "$FOUR_FIRST" || "${ONE_FIRST%% | *}" == "${FOUR_FIRST%% | *}" ]]; then
  echo "ERROR: Demo travelers one and four need different first suggestions, each with a reason." >&2
  echo "       Check the catalog.graph-* queues and their DLQs, then the two republish routes." >&2
  exit 1
fi

echo "Marking the past bookings as paid in booking_db (for the income statistics)..."
# PAYPAL for travelers one and three, CARD for two and four: always the same for one traveler.
PAYPAL_USERS="{$TRAVELER_ONE_ID,$TRAVELER_THREE_ID}"
CARD_USERS="{$TRAVELER_TWO_ID,$TRAVELER_FOUR_ID}"
if local_postgres_ready; then
  # Fes 20 days before its start, Atlas 50: the income falls in two months.
  mark_past_bookings_paid "$FES_ID" "Demo — Fes Discovery (Past)" 20
  mark_past_bookings_paid "$ATLAS_ID" "Demo — Atlas Mountains (Past)" 50
  PAID_LINE="the 5 Atlas and Fes past bookings are marked paid"
else
  PAID_LINE="the 5 Atlas and Fes past bookings are not marked paid (step skipped, see above)"
fi

echo
echo "Demo data is ready."
echo "Managers: $MANAGER_ONE_ID, $MANAGER_TWO_ID"
echo "Travelers: 4"
echo "Travels: 3 past + 2 upcoming + 1 starting $last_minute"
echo "Bookings: 10 confirmed + 1 cancelled; $PAID_LINE"
echo "First suggestions: traveler one [$ONE_FIRST], traveler four [$FOUR_FIRST]"
echo "To make a real payment: README.md, \"Try a payment\"."
