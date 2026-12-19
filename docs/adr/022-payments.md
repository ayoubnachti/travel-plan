# ADR-022: Payments

- **Status:** Accepted. Replaces ADR-014.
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
