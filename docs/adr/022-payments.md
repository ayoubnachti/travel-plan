# ADR-022: Payments

- **Status:** Accepted. Replaces ADR-014. Amended 2026-12-30 in TP-105: real payments with PayPal, see below.
- **Date:** 2026-12-18
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks the admin to manage payment methods, and to integrate payment providers such as Stripe and PayPal. The audit checks create, read, update and delete on payment methods, with correct errors.

ADR-014 planned more than that: a sandbox test payment (Stripe Checkout, PayPal Orders), signed webhooks, and a `transactions` table. Two things changed:

- **Scope cut on 2026-12-11** (issue #21): payment methods CRUD only. No Checkout or Orders flow, no webhooks, no transactions.
- **Stripe:** no Stripe account is possible from Morocco (issue #42). We do not borrow a foreign account. A PayPal sandbox account exists. Its keys are held by Ayoub, outside the repo, and the app does not use them.

This ADR records what was built. Details: `docs/payment-api.md`. Tables: `docs/schema.md`.

## Decision

**Payment methods only.** The `payment` service stores one record per provider. The admin can create, read, update and delete them. Every route needs an `ADMIN` token (ADR-013). There is no open route.

| Field | Meaning |
|---|---|
| `provider` | `STRIPE` or `PAYPAL`. A `CHECK` lists the allowed values. `UNIQUE (provider)`: one record per provider, a second one gives 409. |
| `display_name` | Free text, up to 100 characters, trimmed. |
| `available` | Whether the platform can offer this provider. Set by the service, not by the API. |
| `enabled` | The admin's on/off switch. |

**Stripe is always unavailable.** The service sets `available = false` for Stripe. The database refuses `STRIPE` with `available = true` (`payment_methods_stripe_unavailable_check`).

**Deleting a method in use gives 409, never a cascade.** Anything that points to a method uses a foreign key with `ON DELETE RESTRICT` (ADR-007). The database refuses the delete, and the API answers 409 "Disable it instead". In phase 1 the only such table is `payment_method_references`, a stand-in for future transactions. Nothing in the app writes to it yet.

**Not linked to users.** A payment method is a platform setting, not a user's card. It has no user id. `payment` does not consume `user.deleted`.

**No provider keys.** The only secret is the `payment_svc` database login, read from Vault `secret/payment/db` with the `payment` AppRole (ADR-016).

**No card data.** We never see or store card numbers.

Migration: `backend/payment/src/main/resources/db/migration/V1__payment_methods.sql`.

## Amendment (TP-105, 2026-12-30): real payments with PayPal

- Travelers now pay for a travel with PayPal or a card. PayPal processes both, with one sandbox account. This replaces "Payment methods only", "No provider keys" and "No money moves" above.
- **Order:** the traveler approves, booking takes the place, then we take the money. Nobody pays for a full travel.
- **No answer from PayPal:** the booking stays `PENDING` and keeps its place. The same request, sent again, finishes it. The money is taken once.
- **Cancelling refunds in full.** The refund comes first, the cancel after. Exception: deleting a user gives no refund.
- **`payments` replaces `payment_method_references`.** A method with payments can't be deleted (409).
- **PayPal and Card are created by a migration,** both switched on. The admin switches them off or renames them.
- **Card data never reaches us.** PayPal's own form fields receive it. This follows "Our own card form" under "Not adopted".
- **One lock per payment.** The row stays locked during a capture or a refund, so the two can't overlap. Cost: one database connection held for up to about 12 seconds.
- **Time limits:** 2 s to connect to PayPal; 3 s for its answer, 10 s for a capture or a refund. `booking` waits 4 s for `payment`, the gateway 5 s. If `booking` stops waiting, the page sends the request again.
- Not adopted:
  - **Webhooks.** We start every capture and refund, so we get the answer directly. They would need a public route and signature checks.
  - **PayPal's Java SDK.** We make five simple calls. Spring's own client does it without a new dependency.
  - **PayPal's older browser SDK (v5).** PayPal marks it as deprecated. We use v6.
- Known limits:
  - A `PENDING` booking keeps its place until someone finishes or cancels it.
  - We don't see a refund made on PayPal's website, or a dispute.
  - The bank check result (3-D Secure) is read in the browser only.
  - An order that nobody approved stays `CREATED` in our table. It can never take money.
  - Sandbox only.

Details: [payment-api.md](../payment-api.md), [booking-api.md](../booking-api.md), [contracts.md](../contracts.md) sections 4 and 5.

## Not adopted

- **The sandbox test payment, webhooks and transactions of ADR-014.** Cut on 2026-12-11 (issue #21).
- **A Stripe account from another country.** Not ours to use (issue #42).
- **A `transactions` table with nothing writing to it.** Out of scope after the cut. The reference table is enough to enforce and test the `RESTRICT` rule.
- **Cascading the delete.** It would erase payment history once transactions exist.
- **Our own card form.** We would handle card data and fall under much stricter rules (PCI DSS).

## Consequences

- The brief's "integrate payment providers" is covered by method records only. No money moves, and no provider API is called. We say this openly in the audit.
- The 409 on delete cannot be reached through the API yet. It is proven by tests (`PaymentPersistenceIntegrationTest`, `PaymentMethodServiceTest`) and by a manual insert (`docs/payment-api.md`, "Check it by hand").
- Two edits of the same method at the same time: the last one wins. There is no optimistic locking (`@Version`) on this table.
- Adding a provider needs a new migration, because the `CHECK` lists the providers.
- Stripe stays unavailable until an account is possible from Morocco.
- Real payments would need, later: a transactions table pointing to `payment_methods` with `RESTRICT`, provider keys in Vault, and signed webhook routes. Those routes would be the first API routes open without an `ADMIN` token (ADR-013).
