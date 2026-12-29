# Payments API

Paying for a travel through PayPal (TP-105, L7) and the admin CRUD for payment methods (TP-21). Lives
in the `payment` service, behind the gateway at `https://travel.ayoubnachti.dev/api/payments` and
`/api/payment-methods` (dev: `http://127.0.0.1:8080/api/...`). Contract: [contracts.md](contracts.md)
section 5. Login and tokens: [auth.md](auth.md). Tables: [schema.md](schema.md#payment_db-tp-21).
Error format: ADR-020. Decisions: ADR-022 (payments), ADR-007 (`ON DELETE RESTRICT`).

**Scope (TP-105 step 1):** the pay screen's settings and creating a PayPal sandbox order. Capture,
refund, the `/internal/**` routes and the link to `booking` come in the next steps. No money moves
yet. Stripe is a record marked unavailable (not offered in Morocco).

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
   `Authorization` header of both PayPal calls with a JWT in the security context.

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

Timeouts: `travel` 1 s connect and 2 s read, PayPal 1 s connect and 3 s read (the gateway gives up
after 5 s). A timeout, a 4xx, a 5xx or an answer without an order id is 503; the log gets the
status, PayPal's `debug_id` and the issue names.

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
  any `toString()`.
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

- **A created order is not paid yet.** Capture and refund come in the next steps of TP-105; until
  then a `CREATED` payment stays `CREATED`.
- **Two edits of the same method at once:** the last one wins (no `@Version` yet).
- **`available` is fixed per provider** (Stripe false, PayPal and Card true); there is no API to
  change it.
- **Adding a provider** needs a new migration: the `CHECK (provider IN …)` constraint lists them.
