#!/usr/bin/env bash
# End-to-end journey on the LOCAL dev stack, through the gateway: sign up, pay by card, subscribe,
# send the same subscription again, cancel with a refund, remove the test traveler.
#
#   1. sign up a new traveler with a unique name, log in
#   2. pick an upcoming paid travel that starts in more than 3 days and has places left
#   3. POST /api/payments with method CARD: note the amount and the PayPal order id
#   4. approve the order at the PayPal SANDBOX with PayPal's public test card
#      (POST /v2/checkout/orders/{id}/confirm-payment-source). If PayPal does not answer APPROVED,
#      the script prints the approval link and waits until the order is approved by hand.
#   5. POST /api/bookings with the paymentId: 201 CONFIRMED, amount = the travel's price, one place less
#   6. the same request again: 200, the same booking, no second booking, no second capture at PayPal
#   7. cancel: the booking is CANCELLED, the place is free again, PayPal shows the capture refunded
#   8. remove the test traveler as admin, also after a failure (a paid booking is cancelled first,
#      so the money goes back)
# Each step prints OK or FAIL. Exit code 0 only if every step passed. Runs by hand, not in Jenkins.
#
# Our app never sees a card number (PCI DSS): PayPal's form takes it in the browser. This script
# plays the browser's part with PayPal's PUBLIC sandbox test card, so it only ever runs against the
# PayPal sandbox and the local stack.
#
# Needs: bash, curl, jq, openssl, GNU date. The dev stack up with PayPal SANDBOX keys in .env
# (README.md, "Try a payment"); the script reads PAYPAL_CLIENT_ID and PAYPAL_CLIENT_SECRET from
# .env itself and never prints them.
# Env:
#   USER_ADMIN_PASSWORD   seeded admin password of the dev stack (for step 8)
#   API_BASE              optional, default http://127.0.0.1:8080; only 127.0.0.1 or localhost
#   E2E_APPROVAL_TIMEOUT  optional, seconds to wait for an approval by hand (default 900)
# Run:
#   USER_ADMIN_PASSWORD=... ./scripts/e2e-journey.sh
set -Eeuo pipefail

API_BASE="${API_BASE:-http://127.0.0.1:8080}"
API_BASE="${API_BASE%/}"
PAYPAL_API="https://api-m.sandbox.paypal.com"   # sandbox only, on purpose not configurable
# PayPal's public sandbox test card (README.md, "Try a payment"). Not a secret.
TEST_CARD_NUMBER="4012888888881881"
APPROVAL_TIMEOUT="${E2E_APPROVAL_TIMEOUT:-900}"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

die() { echo "ERROR: $*" >&2; exit 2; }

if [[ ! "$API_BASE" =~ ^http://(127\.0\.0\.1|localhost)(:[0-9]+)?$ ]]; then
  die "API_BASE must be the local stack (http://127.0.0.1:<port> or http://localhost:<port>), not $API_BASE"
fi
: "${USER_ADMIN_PASSWORD:?Export USER_ADMIN_PASSWORD, the seeded admin password of your dev stack}"
[[ "$APPROVAL_TIMEOUT" =~ ^[0-9]+$ ]] || die "E2E_APPROVAL_TIMEOUT must be a number of seconds"
for tool in curl jq openssl; do
  command -v "$tool" >/dev/null || die "$tool is required"
done

# jq on Windows ends its lines with CRLF: strip the CR so ids compare in bash.
jq() {
  command jq "$@" | tr -d '\r'
}

env_value() {
  sed -n "s/^$1=//p" "$REPO_ROOT/.env" | tr -d '\r' | tail -n 1
}

[[ -f "$REPO_ROOT/.env" ]] || die ".env not found: start the dev stack with ./scripts/dev-up.sh first"
PAYPAL_CLIENT_ID="$(env_value PAYPAL_CLIENT_ID)"
PAYPAL_CLIENT_SECRET="$(env_value PAYPAL_CLIENT_SECRET)"
if [[ -z "$PAYPAL_CLIENT_ID" || -z "$PAYPAL_CLIENT_SECRET" \
      || "$PAYPAL_CLIENT_ID$PAYPAL_CLIENT_SECRET" == *dev-only* ]]; then
  die ".env has the fake PayPal keys (or none): this test needs a PayPal SANDBOX app.
  Put its keys in PAYPAL_CLIENT_ID and PAYPAL_CLIENT_SECRET in .env, run ./scripts/dev-up.sh
  again (README.md, \"Try a payment\"), then run this script again."
fi

# Tokens, passwords and keys never go on a command line: curl reads them from a config file
# (mode 0600) in a private temp directory, removed at the end.
WORK_DIR="$(mktemp -d)"
chmod 0700 "$WORK_DIR"
AUTH_FILE="$WORK_DIR/auth"

write_auth() {   # write_auth header|user <value>
  (umask 077; printf '%s = "%s"\n' "$1" "$2" > "$AUTH_FILE")
}

HTTP_STATUS=""
HTTP_BODY=""

# request METHOD URL [token] [json body]. The body goes on stdin.
request() {
  local method="$1" url="$2" token="${3:-}" data="${4:-}" response
  local -a args=(-sS -X "$method" "$url")

  : > "$AUTH_FILE"
  if [[ -n "$token" ]]; then
    write_auth header "Authorization: Bearer $token"
  fi
  args+=(-K "$AUTH_FILE")
  if [[ -n "$data" ]]; then
    args+=(-H "Content-Type: application/json" --data-binary @-)
  fi

  HTTP_STATUS="000"
  HTTP_BODY=""
  response="$(printf '%s' "$data" | curl "${args[@]}" -w $'\n%{http_code}')" || return 0
  HTTP_STATUS="${response##*$'\n'}"
  HTTP_BODY="${response%$'\n'*}"
}

api() { request "$1" "${API_BASE}$2" "${3:-}" "${4:-}"; }

FAILED=0
CURRENT_STEP=""
step() { CURRENT_STEP="$1"; }
ok() { printf 'OK   %s: %s\n' "$CURRENT_STEP" "$*"; }
fail() {
  printf 'FAIL %s: %s\n' "$CURRENT_STEP" "$*"
  if [[ -n "$HTTP_BODY" ]]; then
    printf '     last answer: HTTP %s %s\n' "$HTTP_STATUS" "$(printf '%s' "$HTTP_BODY" | head -c 400)"
  fi
  FAILED=1
  exit 1
}

PAYPAL_TOKEN=""
paypal_token() {
  write_auth user "${PAYPAL_CLIENT_ID}:${PAYPAL_CLIENT_SECRET}"
  local response
  response="$(curl -sS -X POST "$PAYPAL_API/v1/oauth2/token" -K "$AUTH_FILE" \
    -d grant_type=client_credentials -w $'\n%{http_code}')" || response=$'\n000'
  : > "$AUTH_FILE"
  [[ "${response##*$'\n'}" == "200" ]] || return 1
  PAYPAL_TOKEN="$(jq -r '.access_token // empty' <<<"${response%$'\n'*}")"
  [[ -n "$PAYPAL_TOKEN" ]]
}

paypal_order() {   # GET the order into HTTP_BODY
  request GET "$PAYPAL_API/v2/checkout/orders/$1" "$PAYPAL_TOKEN"
}

STAMP="$(date -u +%Y%m%d%H%M%S)"
USERNAME="e2e.${STAMP}.$(openssl rand -hex 3)"
TRAVELER_PASSWORD="$(openssl rand -hex 16)"
TRAVELER_TOKEN=""
TRAVELER_ID=""
BOOKING_ID=""
BOOKING_CANCELLED=0
APPROVED_BY_HAND=0

cleanup() {
  local status=$?
  trap - EXIT ERR
  set +e
  step "8 remove the test traveler"
  if [[ -n "$TRAVELER_ID" ]]; then
    if [[ -n "$BOOKING_ID" && "$BOOKING_CANCELLED" -eq 0 && -n "$TRAVELER_TOKEN" ]]; then
      # user.deleted cancels without a refund: cancel first so the sandbox money goes back.
      api DELETE "/api/bookings/$BOOKING_ID" "$TRAVELER_TOKEN"
      echo "     cancelled booking $BOOKING_ID first: HTTP $HTTP_STATUS"
    fi
    local payload admin_token=""
    payload="$(jq -n --arg p "$USER_ADMIN_PASSWORD" '{username: "admin", password: $p}')"
    api POST /api/auth/login "" "$payload"
    if [[ "$HTTP_STATUS" == "200" ]]; then
      admin_token="$(jq -r '.accessToken' <<<"$HTTP_BODY")"
      api DELETE "/api/users/$TRAVELER_ID" "$admin_token"
      if [[ "$HTTP_STATUS" == "204" ]]; then
        api GET "/api/users/$TRAVELER_ID" "$admin_token"
        if [[ "$HTTP_STATUS" == "404" ]]; then
          printf 'OK   %s: %s deleted (204, then GET 404)\n' "$CURRENT_STEP" "$USERNAME"
        else
          printf 'FAIL %s: DELETE said 204 but GET says HTTP %s\n' "$CURRENT_STEP" "$HTTP_STATUS"
          FAILED=1
        fi
      else
        printf 'FAIL %s: DELETE /api/users/%s answered HTTP %s\n' "$CURRENT_STEP" "$TRAVELER_ID" "$HTTP_STATUS"
        FAILED=1
      fi
    else
      printf 'FAIL %s: admin login answered HTTP %s; delete %s (%s) by hand\n' \
        "$CURRENT_STEP" "$HTTP_STATUS" "$USERNAME" "$TRAVELER_ID"
      FAILED=1
    fi
  else
    printf 'OK   %s: nothing to remove (no traveler was created)\n' "$CURRENT_STEP"
  fi
  rm -rf "$WORK_DIR"
  echo
  if [[ "$FAILED" -eq 0 && "$status" -eq 0 ]]; then
    if [[ "$APPROVED_BY_HAND" -eq 1 ]]; then
      echo "RESULT: PASS (semi-automatic: the PayPal order was approved by hand)"
    else
      echo "RESULT: PASS"
    fi
    exit 0
  fi
  echo "RESULT: FAIL"
  exit 1
}
trap cleanup EXIT
trap 'exit 1' INT TERM
trap 'fail "unexpected error (line $LINENO): $BASH_COMMAND"' ERR

echo "E2E journey on $API_BASE, PayPal sandbox $PAYPAL_API"
echo

# ---- 1 ------------------------------------------------------------------------------------------
step "1 sign up and log in"
payload="$(jq -n --arg u "$USERNAME" --arg p "$TRAVELER_PASSWORD" \
  '{username: $u, email: ($u + "@example.com"), fullName: "E2E Journey", password: $p}')"
api POST /api/auth/register "" "$payload"
[[ "$HTTP_STATUS" == "201" ]] || fail "register answered HTTP $HTTP_STATUS (expected 201)"
payload="$(jq -n --arg u "$USERNAME" --arg p "$TRAVELER_PASSWORD" '{username: $u, password: $p}')"
api POST /api/auth/login "" "$payload"
[[ "$HTTP_STATUS" == "200" ]] || fail "login answered HTTP $HTTP_STATUS (expected 200)"
TRAVELER_TOKEN="$(jq -r '.accessToken // empty' <<<"$HTTP_BODY")"
api GET /api/users/me "$TRAVELER_TOKEN"
[[ "$HTTP_STATUS" == "200" ]] || fail "GET /api/users/me answered HTTP $HTTP_STATUS"
TRAVELER_ID="$(jq -r '.id' <<<"$HTTP_BODY")"
[[ "$(jq -r '.role' <<<"$HTTP_BODY")" == "TRAVELER" ]] || fail "the new account is not a TRAVELER"
ok "$USERNAME signed up (201), logged in (200), TRAVELER $TRAVELER_ID"

# ---- 2 ------------------------------------------------------------------------------------------
step "2 pick a travel"
min_start="$(date -u -d '+4 days' +%Y-%m-%d)"   # more than 3 days from today
TRAVEL_ID=""; TRAVEL_PRICE=""; TRAVEL_TITLE=""; PLACES_BEFORE=""
page=0; total_pages=1
while [[ -z "$TRAVEL_ID" && "$page" -lt "$total_pages" ]]; do
  api GET "/api/travels/upcoming?page=${page}&size=50" "$TRAVELER_TOKEN"
  [[ "$HTTP_STATUS" == "200" ]] || fail "GET /api/travels/upcoming answered HTTP $HTTP_STATUS"
  total_pages="$(jq -r '.totalPages // 1' <<<"$HTTP_BODY")"
  candidates="$(jq -r --arg min "$min_start" \
    '.content[] | select(.price > 0 and .startDate >= $min) | .id' <<<"$HTTP_BODY")"
  body="$HTTP_BODY"
  for id in $candidates; do
    api GET "/api/bookings/places?travelId=$id" "$TRAVELER_TOKEN"
    [[ "$HTTP_STATUS" == "200" ]] || continue
    places="$(jq -r '.placesLeft' <<<"$HTTP_BODY")"
    if [[ "$places" -gt 0 ]]; then
      TRAVEL_ID="$id"
      PLACES_BEFORE="$places"
      TRAVEL_PRICE="$(jq -r --arg id "$id" '.content[] | select(.id == $id) | .price' <<<"$body")"
      TRAVEL_TITLE="$(jq -r --arg id "$id" '.content[] | select(.id == $id) | "\(.title), starts \(.startDate)"' <<<"$body")"
      break
    fi
  done
  page=$((page + 1))
done
HTTP_BODY=""
[[ -n "$TRAVEL_ID" ]] || fail "no upcoming paid travel starting on or after $min_start with places left (demo data: ./scripts/demo-data.sh)"
ok "\"$TRAVEL_TITLE\" ($TRAVEL_ID), price $TRAVEL_PRICE, $PLACES_BEFORE places left"

# ---- 3 ------------------------------------------------------------------------------------------
step "3 create the payment"
payload="$(jq -n --arg t "$TRAVEL_ID" '{travelId: $t, method: "CARD"}')"
api POST /api/payments "$TRAVELER_TOKEN" "$payload"
if [[ "$HTTP_STATUS" == "503" ]]; then
  # The first PayPal call after a restart can be slow (docs/ops/deploy.md, "Before a demo").
  echo "     503 (PayPal slow after a restart?): one more try in 5 s"
  sleep 5
  api POST /api/payments "$TRAVELER_TOKEN" "$payload"
fi
[[ "$HTTP_STATUS" == "201" ]] || fail "POST /api/payments answered HTTP $HTTP_STATUS (expected 201)"
PAYMENT_ID="$(jq -r '.id' <<<"$HTTP_BODY")"
PAYMENT_AMOUNT="$(jq -r '.amount' <<<"$HTTP_BODY")"
ORDER_ID="$(jq -r '.paypalOrderId' <<<"$HTTP_BODY")"
[[ "$(jq -r '.method' <<<"$HTTP_BODY")" == "CARD" ]] || fail "the payment's method is not CARD"
jq -e --argjson p "$TRAVEL_PRICE" '.amount == $p' <<<"$HTTP_BODY" >/dev/null \
  || fail "payment amount $PAYMENT_AMOUNT is not the travel's price $TRAVEL_PRICE"
ok "payment $PAYMENT_ID (201), amount $PAYMENT_AMOUNT $(jq -r '.currency' <<<"$HTTP_BODY"), PayPal order $ORDER_ID"

# ---- 4 ------------------------------------------------------------------------------------------
step "4 approve at PayPal (sandbox)"
HTTP_BODY=""
paypal_token || fail "no PayPal sandbox token: check the sandbox keys in .env"
expiry="$(date -u -d '+2 years' +%Y-%m)"
payload="$(jq -n --arg n "$TEST_CARD_NUMBER" --arg e "$expiry" \
  '{payment_source: {card: {number: $n, expiry: $e, security_code: "123", name: "E2E Journey"}}}')"
request POST "$PAYPAL_API/v2/checkout/orders/$ORDER_ID/confirm-payment-source" "$PAYPAL_TOKEN" "$payload"
order_status="$(jq -r '.status // empty' <<<"$HTTP_BODY" 2>/dev/null || true)"
if [[ "$HTTP_STATUS" == "200" && "$order_status" == "APPROVED" ]]; then
  ok "confirm-payment-source with the test card: HTTP 200, order $ORDER_ID APPROVED"
else
  echo "     PayPal did not approve it automatically: HTTP $HTTP_STATUS, status ${order_status:-none}"
  echo "     $(printf '%s' "$HTTP_BODY" | jq -c '{name, message, details: [.details[]?.issue]}' 2>/dev/null || true)"
  paypal_order "$ORDER_ID"
  link="$(jq -r '[.links[]? | select(.rel == "payer-action" or .rel == "approve") | .href][0] // empty' <<<"$HTTP_BODY" 2>/dev/null || true)"
  echo "     Approve it by hand (private window, the sandbox buyer or the test card $TEST_CARD_NUMBER):"
  echo "     ${link:-no approval link in the order: $PAYPAL_API/v2/checkout/orders/$ORDER_ID}"
  echo "     Waiting up to ${APPROVAL_TIMEOUT} s ..."
  deadline=$(( $(date +%s) + APPROVAL_TIMEOUT ))
  while :; do
    paypal_order "$ORDER_ID"
    order_status="$(jq -r '.status // empty' <<<"$HTTP_BODY" 2>/dev/null || true)"
    [[ "$order_status" != "APPROVED" ]] || break
    [[ "$(date +%s)" -lt "$deadline" ]] || fail "order $ORDER_ID still ${order_status:-unknown} after ${APPROVAL_TIMEOUT} s"
    sleep 5
  done
  APPROVED_BY_HAND=1
  ok "order $ORDER_ID APPROVED by hand (semi-automatic)"
fi
HTTP_BODY=""

# ---- 5 ------------------------------------------------------------------------------------------
step "5 subscribe with the payment"
BOOKING_REQUEST="$(jq -n --arg t "$TRAVEL_ID" --arg p "$PAYMENT_ID" '{travelId: $t, paymentId: $p}')"
api POST /api/bookings "$TRAVELER_TOKEN" "$BOOKING_REQUEST"
# Any answer with a booking (also 202 PENDING): the cleanup cancels it, so the money goes back.
if [[ "$HTTP_STATUS" =~ ^20[012]$ ]]; then BOOKING_ID="$(jq -r '.id // empty' <<<"$HTTP_BODY")"; fi
[[ "$HTTP_STATUS" == "201" ]] || fail "POST /api/bookings answered HTTP $HTTP_STATUS (expected 201)"
[[ "$(jq -r '.status' <<<"$HTTP_BODY")" == "CONFIRMED" ]] || fail "booking status is not CONFIRMED"
jq -e --argjson p "$TRAVEL_PRICE" '.amountPaid == $p' <<<"$HTTP_BODY" >/dev/null \
  || fail "amountPaid $(jq -r '.amountPaid' <<<"$HTTP_BODY") is not the travel's price $TRAVEL_PRICE"
paid_with="$(jq -r '.paidWith' <<<"$HTTP_BODY")"
api GET "/api/bookings/places?travelId=$TRAVEL_ID" "$TRAVELER_TOKEN"
places_after="$(jq -r '.placesLeft' <<<"$HTTP_BODY")"
[[ "$places_after" -eq $((PLACES_BEFORE - 1)) ]] || fail "places left: $places_after (expected $((PLACES_BEFORE - 1)))"
HTTP_BODY=""
ok "booking $BOOKING_ID 201 CONFIRMED, amountPaid $TRAVEL_PRICE, paidWith $paid_with, places $PLACES_BEFORE -> $places_after"

# ---- 6 ------------------------------------------------------------------------------------------
step "6 the same request again"
api POST /api/bookings "$TRAVELER_TOKEN" "$BOOKING_REQUEST"
[[ "$HTTP_STATUS" == "200" ]] || fail "the resend answered HTTP $HTTP_STATUS (expected 200)"
[[ "$(jq -r '.id' <<<"$HTTP_BODY")" == "$BOOKING_ID" ]] || fail "the resend returned another booking"
api GET /api/bookings/me "$TRAVELER_TOKEN"
count="$(jq --arg t "$TRAVEL_ID" '[.[] | select(.travelId == $t)] | length' <<<"$HTTP_BODY")"
[[ "$count" -eq 1 ]] || fail "$count bookings on this travel in My trips (expected 1)"
api GET "/api/bookings/places?travelId=$TRAVEL_ID" "$TRAVELER_TOKEN"
[[ "$(jq -r '.placesLeft' <<<"$HTTP_BODY")" -eq "$places_after" ]] || fail "places left changed on the resend"
paypal_order "$ORDER_ID"
captures="$(jq '[.purchase_units[].payments.captures[]?] | length' <<<"$HTTP_BODY")"
[[ "$captures" -eq 1 ]] || fail "$captures captures on PayPal order $ORDER_ID (expected 1)"
HTTP_BODY=""
ok "200 with the same booking, 1 booking in My trips, places still $places_after, 1 capture at PayPal"

# ---- 7 ------------------------------------------------------------------------------------------
step "7 cancel with a refund"
api DELETE "/api/bookings/$BOOKING_ID" "$TRAVELER_TOKEN"
[[ "$HTTP_STATUS" == "204" ]] || fail "DELETE /api/bookings/$BOOKING_ID answered HTTP $HTTP_STATUS (expected 204)"
BOOKING_CANCELLED=1
api GET "/api/bookings/$BOOKING_ID" "$TRAVELER_TOKEN"
[[ "$(jq -r '.status' <<<"$HTTP_BODY")" == "CANCELLED" ]] || fail "booking status is not CANCELLED"
api GET "/api/bookings/places?travelId=$TRAVEL_ID" "$TRAVELER_TOKEN"
places_end="$(jq -r '.placesLeft' <<<"$HTTP_BODY")"
[[ "$places_end" -eq "$PLACES_BEFORE" ]] || fail "places left: $places_end (expected $PLACES_BEFORE again)"
paypal_order "$ORDER_ID"
capture_status="$(jq -r '[.purchase_units[].payments.captures[]?.status][0] // empty' <<<"$HTTP_BODY")"
refunds="$(jq '[.purchase_units[].payments.refunds[]?] | length' <<<"$HTTP_BODY")"
[[ "$capture_status" == "REFUNDED" ]] || fail "PayPal capture status is ${capture_status:-none} (expected REFUNDED)"
HTTP_BODY=""
ok "204, booking CANCELLED, places back to $places_end, PayPal capture REFUNDED ($refunds refund)"
