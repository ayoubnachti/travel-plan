# Payment methods API

Admin CRUD for payment methods (TP-21). Lives in the `payment` service, behind the gateway at
`https://travel.ayoubnachti.dev/api/payment-methods` (dev: `http://127.0.0.1:8080/api/payment-methods`).
Login and tokens: [auth.md](auth.md). Tables: [schema.md](schema.md#payment_db-tp-21). Error format:
ADR-020. Decisions: ADR-014 (payments), ADR-007 (`ON DELETE RESTRICT`).

**Scope (Dec 11, issue #21):** payment method records only. No Stripe Checkout, no PayPal Orders,
no webhooks, no transactions. Stripe is a record marked unavailable (not offered in Morocco).

## Explain it in the audit

1. Every route needs an `ADMIN` access token, like every API in phase 1 (401 without, 403 with
   another role). Both come back as ProblemDetail.
2. **One record per provider** (`STRIPE`, `PAYPAL`): a second one gives 409. The service checks
   first; the `UNIQUE (provider)` constraint catches the case where both replicas create the same
   provider at the same moment, and that is a 409 too.
3. **Stripe is always unavailable.** The service sets `available = false` for Stripe, the API cannot
   change it, and a `CHECK` constraint in the database refuses `STRIPE` with `available = true`.
   `available` is what the platform can offer; `enabled` is the admin's on/off switch.
4. **Deleting a method that is in use gives 409, never a cascade** (ADR-014, ADR-007). Payment
   history must not disappear with its method. Anything that points to a method does it with a
   foreign key `ON DELETE RESTRICT`; the database refuses the delete and the API answers 409
   "Disable it instead". In phase 1 that is `payment_method_references` (see Known limits).
5. **No owner, so nothing to cascade from users.** A payment method is a platform setting, not a
   user's card: it has no `userId`. Deleting or changing a user (TP-16, `user.deleted`) does not
   touch payment methods, and `payment` does not consume `user.events`.
6. **No bad input gives a 500:** bad JSON, an unknown provider, a blank or too long name, a missing
   `enabled` and an id that is not a UUID are all 400 ProblemDetail.
7. **Secrets:** the only secret is the `payment_svc` database login, read from Vault
   `secret/payment/db` with the `payment` AppRole ([dev-vault.md](ops/dev-vault.md)). No provider
   key is used in this scope.

## Endpoints

All need `Authorization: Bearer <ADMIN access token>`. Every error body is
`application/problem+json`.

| Method and path | Request | Success | Errors |
|---|---|---|---|
| `POST /api/payment-methods` | `{"provider","displayName","enabled"}` | 201, `Location: /api/payment-methods/{id}`, method | 400 bad JSON, `provider` not `STRIPE`/`PAYPAL`, `displayName` blank or over 100, `enabled` missing or null; 409 a method for this provider already exists |
| `GET /api/payment-methods` | | 200 list (no paging: at most one per provider) | |
| `GET /api/payment-methods/{id}` | | 200 method | 400 id not a UUID, 404 |
| `PUT /api/payment-methods/{id}` | `{"displayName","enabled"}` | 200 method | 400 (same rules as `POST`), 404 |
| `DELETE /api/payment-methods/{id}` | | 204 | 400, 404, 409 the method is in use |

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

- `PaymentMethodControllerTest` (`@WebMvcTest`, service mocked): each status in the table above,
  ProblemDetail on every error, 401 without a token and 403 for `TRAVELER` and `TRAVEL_MANAGER` on
  all five routes, with the service never called.
- `PaymentMethodServiceTest` (Mockito): trim, Stripe unavailable, duplicate → 409 from the check and
  from the constraint, unknown id → 404 on get / update / delete without writing, `RESTRICT` on
  delete → 409.
- `PaymentPersistenceIntegrationTest` (Testcontainers, `postgres:18.7`): Flyway creates the schema
  and Hibernate validates it; duplicate provider refused; the database refuses an available Stripe;
  a referenced method cannot be deleted, an unused one can.
- `SecurityTest` (on the ping route): changed, expired, other-issuer and other-key tokens → 401.

## Check it by hand (dev stack)

Start with `./scripts/dev-up.sh`, log in as the seeded ADMIN (README, "Log in"), and get a
`TRAVELER` token too.

```bash
G=http://127.0.0.1:8080/api/payment-methods
A="Authorization: Bearer $ADMIN"; J="Content-Type: application/json"

curl -i $G                                                   # 401
curl -i -H "Authorization: Bearer $TRAVELER" $G              # 403
curl -i -H "$A" -H "$J" -d '{"provider":"STRIPE","displayName":"Stripe","enabled":true}' $G   # 201, available=false
curl -i -H "$A" -H "$J" -d '{"provider":"STRIPE","displayName":"Again","enabled":true}' $G    # 409
curl -i -H "$A" -H "$J" -d '{"provider":"PAYPAL","displayName":"PayPal","enabled":true}' $G   # 201, available=true
curl -i -H "$A" -H "$J" -d '{"provider":"BANK","displayName":"x","enabled":true}' $G          # 400
curl -i -H "$A" $G/not-a-uuid                                # 400
curl -i -H "$A" $G/00000000-0000-4000-8000-000000000000      # 404
curl -i -H "$A" -H "$J" -X PUT -d '{"displayName":"PayPal EU","enabled":false}' $G/$PAYPAL_ID # 200

# 409 on delete: nothing in the app references a method yet, so add a reference by hand.
docker compose exec postgres psql -U postgres -d payment_db -c \
  "INSERT INTO payment_method_references VALUES (gen_random_uuid(), '$PAYPAL_ID', now());"
curl -i -H "$A" -X DELETE $G/$PAYPAL_ID                      # 409 "Disable it instead."
curl -i -H "$A" -X DELETE $G/$STRIPE_ID                      # 204, then GET it → 404
```

## Known limits

- **The 409 on delete cannot be reached through the API yet.** `payment_method_references` is the
  stand-in for the future transactions table (out of scope, Dec 11); nothing in the app writes it.
  The `RESTRICT` rule and the 409 are proven by the tests and by the manual insert above.
- **Two edits of the same method at once:** the last one wins (no `@Version` yet).
- **`available` is fixed per provider** (Stripe false, PayPal true); there is no API to change it.
- **Adding a provider** needs a new migration: the `CHECK (provider IN …)` constraint lists them.
