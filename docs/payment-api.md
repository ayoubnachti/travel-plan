# Payments API

Paying for a travel through PayPal (TP-105, L7) and the admin CRUD for payment methods (TP-21). Lives
in the `payment` service, behind the gateway at `https://travel.ayoubnachti.dev/api/payments` and
`/api/payment-methods` (dev: `http://127.0.0.1:8080/api/...`). Contract: [contracts.md](contracts.md)
section 5. Login and tokens: [auth.md](auth.md). Tables: [schema.md](schema.md#payment_db-tp-21).
Error format: ADR-020. Decisions: ADR-022 (payments), ADR-007 (`ON DELETE RESTRICT`).

**Scope (TP-105):** the pay screen's settings, creating a PayPal sandbox order, and the two internal
routes that take the money for a booking and give it back. `booking` calls them when a traveler
subscribes to a paid travel and when a paid booking is cancelled
([booking-api.md](booking-api.md#paying-when-subscribing-l7)); the web app's pay screen is in
[frontend/README.md](../frontend/README.md#payments). Stripe is a record marked unavailable (not
offered in Morocco). Decisions: the TP-105 amendment of ADR-022.

## Explain it in the audit

1. **Paying is open to every role, the rest is `ADMIN` only.** `GET /api/payments/config` and
   `POST /api/payments` need any valid token (`TRAVELER` and up, by method and path). Every
   `/api/payment-methods` route needs `ADMIN` (401 without a token, 403 with another role). Both
   come back as ProblemDetail.
2. **The amount never comes from the browser.** `payment` reads the price from `travel` (forwarding
   the user's token) and ignores any `amount` in the body. The user is the token's `sub`.
3. **Card numbers never reach our servers.** `PAYPAL` and `CARD` are both PayPal orders, with one
   PayPal account and the same keys. The buyer approves in PayPal's window or types the card in
   PayPal's form.
4. **One record per provider** (`STRIPE`, `PAYPAL`, `CARD`): a second one gives 409. The service
   checks first; the `UNIQUE (provider)` constraint catches the case where both replicas create the
   same provider at the same moment, and that is a 409 too. The migration creates `PAYPAL`
   ("PayPal") and `CARD` ("Card"), available and enabled; a `PAYPAL` row that already existed
   keeps its name and its switch.
5. **Stripe is always unavailable.** The service sets `available = false` for Stripe, the API cannot
   change it, and a `CHECK` constraint in the database refuses `STRIPE` with `available = true`.
   `available` is what the platform can offer; `enabled` is the admin's on/off switch. `PAYPAL` and
   `CARD` have separate switches.
6. **Deleting a method that has payments gives 409, never a cascade** (ADR-022, ADR-007). Payment
   history must not disappear with its method. `payments.payment_method_id` is a foreign key
   `ON DELETE RESTRICT`; the database refuses the delete and the API answers 409 "Disable it
   instead".
7. **No bad input gives a 500:** bad JSON, an unknown provider or method (`STRIPE` in a payment), a
   missing field, a blank or too long name and an id that is not a UUID are all 400 ProblemDetail.
8. **Secrets:** the `payment_svc` database login (Vault `secret/payment/db`) and the PayPal sandbox
   app (Vault `secret/payment/paypal`: `client-id`, `client-secret`), both read with the `payment`
   AppRole ([dev-vault.md](ops/dev-vault.md)). The client id is public: the browser needs it. The
   secret and PayPal's access token are never logged (`toString()` hides them).
9. **PayPal never sees our user's token.** The PayPal client has its own `RestClient`, built fresh,
   not the load-balanced one that forwards the user's JWT to `travel`. A test checks the
   `Authorization` header of every PayPal call with a JWT in the security context.
10. **Capture and refund can be sent again.** The money is taken once and given back once: the
    payment row says what already happened, PayPal gets a request id, and two requests for the same
    payment never run at the same time (row lock). See "Sent again" below.
11. **402 only means "refused".** PayPal declined, or the order expired. The payment can't be used
    again: the traveler starts with a new payment.

## Endpoints

Every error body is `application/problem+json`.

### Paying (any role)

| Method and path | Request | Success | Errors |
|---|---|---|---|
| `GET /api/payments/config` | | 200 `{"clientId","currency","methods"}` | |
| `POST /api/payments` | `{"travelId","method"}` | 201 `{"id","travelId","method","amount","currency","paypalOrderId"}` | 400 bad JSON, `travelId` missing or not a UUID, `method` missing or not `PAYPAL`/`CARD`; 404 unknown travel; 409 the travel is free, the method is off, or fewer than 3 days are left; 503 `travel` or PayPal did not answer |

- `currency` is always `EUR`. `methods` lists `PAYPAL` then `CARD`, only those that exist with
  `available` and `enabled` both true. Empty means paying is off.
- `POST /api/payments` has no `Location` header: there is no route to read a payment.
- The checks run in this order: unknown travel (404), free (409), method off (409), fewer than 3 days
  left, in UTC (409). A failed check never calls PayPal.
- Error details: `This travel is free: there is nothing to pay.`, `Paying with CARD is switched
  off.`, `Paying closes 3 days before the travel starts.`, `PayPal is not available right now. Try
  again in a few seconds.`

### The PayPal order

1. **Token:** `POST /v1/oauth2/token` with Basic auth (client id and secret) and
   `grant_type=client_credentials`. Kept in memory until 60 s before it expires; a 401 from PayPal
   forgets it.
2. **Order:** `POST /v2/checkout/orders`, `intent: CAPTURE`, one purchase unit with
   `custom_id` = our payment id and the amount as a string with 2 decimals (`"499.00"`).
   `PayPal-Request-Id` is our payment id. `payment_source` is `card` (3-D Secure when required) or
   `paypal` (`user_action: PAY_NOW`), with no shipping and `travelplan.paypal.return-url` as the
   return and cancel URL.
3. **Save:** the payment is saved as `CREATED` after PayPal answers. No database transaction is open
   during the HTTP calls. If the save fails (500), the order is never approved and no money moves.

Timeouts: `travel` 1 s connect and 2 s read (the gateway gives up after 5 s). PayPal: 2 s connect for
every call; 3 s read for the token, create order and read order; **10 s read for capture and
refund**. A real card capture took more than 3 s at PayPal. `booking` stops waiting after 4 s and
keeps the booking `PENDING`, but `payment` still gets PayPal's answer and saves it, so the next
identical request is answered from the row. A timeout, a 4xx, a 5xx or an answer without an order id is 503; the log gets the
status, PayPal's `debug_id` and the issue names. A call without an answer (any PayPal call) logs the
exception's class, the class of its root cause (`HttpConnectTimeoutException`, `HttpTimeoutException`,
`UnknownHostException`...) and how many milliseconds it took, never the request, its headers or its
body.

### Capture and refund (internal, called by `booking`)

The gateway never routes `/internal/**`: `booking` calls `payment` inside the Docker network and
forwards the user's token (the traveler's, or the manager's or admin's for a cancel). Open to
`TRAVELER` and up, by method and path; 401 without a valid token.

| Method and path | Request | Success | Errors |
|---|---|---|---|
| `POST /internal/payments/{id}/capture` | `{"bookingId","userId","travelId","amount"}`, all required | 200 `{"status":"CAPTURED","amount":499.00,"paidWith":"CARD"}` | 400 bad JSON, a missing field or a bad UUID; 402 refused; 404 unknown payment or not this user's; 409 another travel or amount, another booking, not approved, or already refunded or closed; 503 busy, PayPal did not answer, or PayPal still processing |
| `POST /internal/payments/{id}/refund` | `{"bookingId"}` | 200 `{"status":"REFUNDED","amount":499.00}` or `{"status":"CLOSED","amount":0}` | 400; 404 unknown payment; 409 another booking; 503 busy, PayPal did not answer, or PayPal still processing |

- **Capture checks, in order:** unknown payment or other user (404); other travel or other amount
  (409, compared with `compareTo`, so `499` equals `499.00`); `booking_id` already another booking
  (409); then the status: `CAPTURED` answers 200 from the row, `REFUSED` 402, `REFUNDED` or `CLOSED`
  409, all without calling PayPal. Only `CREATED` goes on.
- **First try:** `booking_id` is saved (and flushed, so a booking id already on another payment is
  409 before PayPal is called), then `POST /v2/checkout/orders/{id}/capture` with
  `Prefer: return=representation` and `PayPal-Request-Id: <payment id>-<booking id>`.
  **Retry** (`booking_id` already this booking): the order is read first
  (`GET /v2/checkout/orders/{id}`). A capture in it is used as it is; a `VOIDED` order is refused;
  otherwise the capture is tried again and PayPal decides.
- **The capture decides, never the order's own status** (an order can be `COMPLETED` with a
  `DECLINED` capture): `COMPLETED` → `CAPTURED` with the capture id and `paidWith` (from
  `payment_source`, else the payment's method), 200; `DECLINED` or `FAILED` → `REFUSED`, 402;
  `PENDING` → 503, nothing changes; `REFUNDED` or `PARTIALLY_REFUNDED` → `REFUNDED`, 409; anything
  else, or no capture → 503, logged.
- **PayPal errors on capture:** 422 `ORDER_ALREADY_CAPTURED` → read the order, then the line above;
  422 `ORDER_NOT_APPROVED` or `PAYER_ACTION_REQUIRED` → 409 and `booking_id` back to null (`booking`
  removes its row; the traveler approves and tries again with a new booking id and the same
  payment); 422 `ORDER_COMPLETION_IN_PROGRESS` → 503; any other 422 → `REFUSED`, 402; 404 (order
  expired) → `REFUSED`, 402; 400, 401, 403, 429, 5xx or a timeout → 503 and `booking_id` kept.
- **Reading the order** fails the same way everywhere (retry, after `ORDER_ALREADY_CAPTURED`, refund
  of a `CREATED` payment): 404 means the order expired; any other error or a timeout is 503 with
  nothing changed.
- **Refund, by status:** `REFUNDED` → 200 with the amount; `CLOSED` or `REFUSED` → 200 `CLOSED`, 0,
  status kept; `CAPTURED` → `POST /v2/payments/captures/{capture id}/refund` with an empty body (a
  full refund) and `PayPal-Request-Id: <payment id>-refund`. Refund `COMPLETED` or `PENDING`, or 422
  `CAPTURE_FULLY_REFUNDED` → `REFUNDED`, 200 (the refund id is logged); anything else → 503, stays
  `CAPTURED`, PayPal's status, `debug_id` and issue logged.
- **Refund of a `CREATED` payment:** the money may have been taken without us getting the answer,
  so the order is read. Capture `COMPLETED` → saved as `CAPTURED`, then refunded (if the refund
  fails, `CAPTURED` and the capture id stay saved); `REFUNDED` or `PARTIALLY_REFUNDED` →
  `REFUNDED`; no capture, `DECLINED`, `FAILED` or 404 → `CLOSED` with the booking id, 200 `CLOSED`,
  0; `PENDING` or unknown → 503.

Error details: `The payment was refused. Start again with a new payment.`, `This payment is not
approved yet. Approve it in PayPal, then try again.`, `This payment is already used by another
booking.`, `This payment is for another travel or another amount.`, `This payment is refunded or
closed. Start again with a new payment.`, `This payment is being processed. Try again in a few
seconds.`, `PayPal is still processing this payment. Try again later.`

### Payment states

| Status | Meaning | Can become |
|---|---|---|
| `CREATED` | the PayPal order exists, no money has moved | `CAPTURED`, `REFUSED`, `REFUNDED`, `CLOSED` |
| `CAPTURED` | the money is taken | `REFUNDED` |
| `REFUSED` | PayPal refused, or the order expired | final |
| `REFUNDED` | the money went back | final |
| `CLOSED` | cancelled before any capture; can't be captured later | final |

### Sent again

`booking` may send a capture or a refund again after a timeout, and two replicas may get requests
for the same payment at once (a retry, or a cancel during a capture).

- **One at a time:** each request locks the payment row (`SELECT ... FOR UPDATE NOWAIT`). A row
  that is already locked is 503 "being processed" at once. The transaction stays open during the
  PayPal call on purpose (unlike `POST /api/payments`), so a refund can't pass a capture that is
  still running. PayPal's timeouts limit how long the row and the database connection are held: up to
  2 s + 10 s for a capture or a refund (plus 2 s + 3 s when the order is read first). A request that
  arrives meanwhile gets 503 "being processed" at once.
- **The row answers first:** a payment that is `CAPTURED`, `REFUNDED`, `CLOSED` or `REFUSED`
  answers from the database, without calling PayPal.
- **PayPal's request id:** a repeated call with the same `PayPal-Request-Id` gets PayPal's first
  answer, not a second capture or refund. PayPal remembers it for 6 hours, so a capture retry reads
  the order first.
- **Nothing is lost on an error:** the rules return an outcome, the transaction commits, and only
  then is the 402, 409 or 503 sent. A `REFUSED` or a freed `booking_id` is saved even though the
  answer is an error.

### Payment methods (`ADMIN` only)

| Method and path | Request | Success | Errors |
|---|---|---|---|
| `POST /api/payment-methods` | `{"provider","displayName","enabled"}` | 201, `Location: /api/payment-methods/{id}`, method | 400 bad JSON, `provider` not `STRIPE`/`PAYPAL`/`CARD`, `displayName` blank or over 100, `enabled` missing or null; 409 a method for this provider already exists |
| `GET /api/payment-methods` | | 200 list (no paging: at most one per provider) | |
| `GET /api/payment-methods/{id}` | | 200 method | 400 id not a UUID, 404 |
| `PUT /api/payment-methods/{id}` | `{"displayName","enabled"}` | 200 method | 400 (same rules as `POST`), 404 |
| `DELETE /api/payment-methods/{id}` | | 204 | 400, 404, 409 the method has payments |

A method in a response:
`{"id","provider","displayName","available","enabled","createdAt","updatedAt"}`.

- `displayName` is trimmed before it is saved.
- `provider` and `available` cannot be changed after creation; `PUT` only changes `displayName`
  and `enabled`.
- `GET /api/payment-methods/ping` is the TP-41 routing check (service + instance id), not a method.

Error details: `A STRIPE payment method already exists.`, `Payment method '<id>' was not found.`,
`This payment method is in use and cannot be deleted. Disable it instead.`

## Tests

All run in `./mvnw verify` in `backend/payment`:

- `PaymentControllerTest` (`@WebMvcTest`, service mocked): 201 body without `Location`, the user
  taken from the token and an `amount` in the body ignored, 404, 409, both 503s, `STRIPE` and
  missing fields give 400, 401 without a token, 200/201 for all three roles,
  `/api/payment-methods` still 403 for a traveler and a manager.
- `PaymentServiceTest` (Mockito, fixed `Clock`): each check and their order, 3 days left passes and
  2 fail, no PayPal call after a failed check, nothing saved when PayPal fails, `config` lists only
  the methods switched on.
- `PayPalClientTest` (`MockRestServiceServer`): exact JSON for `PAYPAL` and `CARD`, `499` sent as
  `"499.00"`, `PayPal-Request-Id` sent, token reused then renewed 60 s before expiry, 401 forgets
  the token, 422, 500, timeout and a missing `id` give 503, and with a user JWT in the security
  context PayPal receives only Basic auth and its own token. The secret and the token are not in
  any `toString()`. Read order, capture and refund: exact URL, headers and body; each 422 issue and
  each error status handed over as it is; a `COMPLETED` order keeps its `DECLINED` capture status;
  `payment_source` gives `paidWith`; a timeout, no token or an unreadable body give "no answer";
  no user JWT sent. Timeouts: 2 s to connect, 10 s read for capture and refund, 3 s for the other
  calls. A call without an answer logs its root cause's class and the milliseconds it took, for all
  five calls, and never the URL, ids, token, secret, headers or body.
- `PayPalTimeoutsTest` (a fake PayPal over real HTTP on localhost, the real HTTP client): a capture
  or a refund that answers after 4 s is still read; the token, create order and read order give up
  after 3 s.
- `SlowCaptureIntegrationTest` (Testcontainers, the same fake PayPal): a capture that answers after
  4 s, longer than `booking` waits, is saved as `CAPTURED`, and the same request again is answered
  from the row in under a second.
- `SettlementServiceTest` (Mockito, no transaction): every check and its order, every row of the
  capture, error and refund tables, no PayPal call when the row already gives the answer, a retry
  reads the order before it captures, a `COMPLETED` order with a `DECLINED` capture is refused, a
  locked row is 503, a booking id already used is 409 without PayPal.
- `SettlementIntegrationTest` (Testcontainers, PayPal client mocked): `REFUSED` still saved after a
  402 and `booking_id` null after "not approved"; capture sent twice → one PayPal capture, same
  answer; two captures at the same time → one wins, the other gets 503 at once, one PayPal capture;
  a timeout then a retry that finds the capture → `CAPTURED`, no second capture call; refund sent
  twice → one PayPal refund; refund of a `CREATED` payment closes it and a later capture is 409; a
  capture found during a failed refund stays saved; the same booking id on a second payment → 409,
  PayPal never called for it.
- `InternalPaymentControllerTest` (`@WebMvcTest`, service mocked): the contract's 200 bodies
  (`CAPTURED`, `REFUNDED`, `CLOSED` with 0), 400 for each missing field, a bad UUID in the body or
  the path and bad JSON, 401 without a token, 402, 404, 409, both 503s, all three roles allowed,
  and a `GET` on the same paths still 403.
- `RemoteClientsTest`: the travel client reads `id`, `startDate` and `price`, forwards the token,
  and maps 404, 5xx and no answer.
- `PaymentMethodControllerTest` (`@WebMvcTest`, service mocked): each status in the methods table,
  ProblemDetail on every error, 401 without a token and 403 for `TRAVELER` and `TRAVEL_MANAGER` on
  all five routes, with the service never called.
- `PaymentMethodServiceTest` (Mockito): trim, Stripe unavailable, duplicate → 409 from the check and
  from the constraint, unknown id → 404 on get / update / delete without writing, `RESTRICT` on
  delete → 409.
- `PaymentPersistenceIntegrationTest` (Testcontainers, `postgres:18.7`): Flyway runs both migrations
  and Hibernate validates the schema; `PAYPAL` and `CARD` exist after V2, and a `PAYPAL` row from
  before V2 keeps its name and its switch (each on a schema of its own, so test order doesn't
  matter); a payment is saved and read back; amount 0 and a duplicate `paypal_order_id` are
  refused; a method with a payment cannot be deleted (409), an unused one can; duplicate provider
  refused; the database refuses an available Stripe.
- `SecurityTest` (on the ping route): changed, expired, other-issuer and other-key tokens → 401.

## Check it by hand (dev stack)

Put real PayPal sandbox keys in `.env`, start with `./scripts/dev-up.sh`, log in as the seeded ADMIN
(README, "Log in"), and get a `TRAVELER` token too. `$TRAVEL` is a paid travel that starts in 3 days
or more.

```bash
G=http://127.0.0.1:8080/api; J="Content-Type: application/json"
A="Authorization: Bearer $ADMIN"; T="Authorization: Bearer $TRAVELER"

curl -i -H "$A" $G/payment-methods                           # 200: PAYPAL and CARD already there
curl -i -H "$T" $G/payment-methods                           # 403
curl -i -H "$T" $G/payments/config                           # 200, client id, ["PAYPAL","CARD"]

curl -i -H "$T" -H "$J" -d "{\"travelId\":\"$TRAVEL\",\"method\":\"PAYPAL\"}" $G/payments   # 201
curl -i -H "$T" -H "$J" -d "{\"travelId\":\"$TRAVEL\",\"method\":\"CARD\"}" $G/payments     # 201
curl -i -H "$T" -H "$J" -d "{\"travelId\":\"$TRAVEL\",\"method\":\"STRIPE\"}" $G/payments   # 400

# Switch CARD off: CARD gives 409 and config lists only PAYPAL. Switch it back on.
curl -i -H "$A" -H "$J" -X PUT -d '{"displayName":"Card","enabled":false}' $G/payment-methods/$CARD_ID
curl -i -H "$A" -H "$J" -X PUT -d '{"displayName":"Card","enabled":true}' $G/payment-methods/$CARD_ID

curl -i -H "$A" -X DELETE $G/payment-methods/$CARD_ID        # 409 "Disable it instead."
curl -i -H "$A" -H "$J" -d '{"provider":"STRIPE","displayName":"Stripe","enabled":true}' \
  $G/payment-methods                                         # 201, available=false
curl -i -H "$A" -X DELETE $G/payment-methods/$STRIPE_ID      # 204, then GET it → 404
```

## Known limits

- **No webhook.** A refund made on PayPal's website is not seen: the payment stays `CAPTURED`. A
  later refund through the API gets 422 `CAPTURE_FULLY_REFUNDED`, which is saved as `REFUNDED`.
- **A payment held by PayPal stays pending.** A capture PayPal holds (`PENDING`) answers 503 and the
  payment stays `CREATED` until someone sends the capture or the refund again; nothing polls PayPal.
- **Two edits of the same method at once:** the last one wins (no `@Version` yet).
- **`available` is fixed per provider** (Stripe false, PayPal and Card true); there is no API to
  change it.
- **Adding a provider** needs a new migration: the `CHECK (provider IN …)` constraint lists them.
- **The 3-D Secure result is checked in the browser only.** The web app reads `liabilityShift` from
  PayPal's card `submit` and does not subscribe on `NO` or `UNKNOWN`. Our API does not check it
  again before the capture.
- **A strict CSP (L12) must allow PayPal's domains** for the SDK's script, frames and calls
  (https://developer.paypal.com/sdk/js/csp/). Today there is no CSP, so nothing blocks them.
