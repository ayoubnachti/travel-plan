# ADR-014: Payments

- **Status:** Replaced by ADR-022 (2026-12-18). Not built as written: the scope was cut on 2026-12-11 (issue #21), and no Stripe account is possible from Morocco (issue #42).
- **Date:** 2026-12-02
- **Deciders:** Ayoub (sign-off), Youssef

## Context

The brief asks the admin to manage payment methods, and to integrate payment providers such as Stripe and PayPal. The audit checks create, read, update and delete on payment methods, with correct errors.

Real payments from travelers come in phase 2 (ADR-001). In phase 1, the admin only needs to set up the methods and prove they work.

## Decision

**Payment methods.** The `payment` service stores one record per method (Stripe, PayPal). A record holds the provider, a display name and whether it is enabled. The admin can create, read, update and delete them.

**API keys live in Vault**, never in the database or the repo (ADR-016).

**Test payment.** The admin can run a test payment with a method, in sandbox mode only:

- Stripe uses Checkout (a payment page hosted by Stripe).
- PayPal uses the Orders API.

The card or PayPal details are typed on the provider's page, never on ours.

**Webhooks.** The provider tells us the result through a webhook. We check the provider's signature on every webhook. Unsigned or wrongly signed calls are refused. The webhook routes are the only routes that do not need an admin token. The signature is their protection.

**Transactions.** Each payment result is saved as a transaction, linked to its payment method.

**No card data.** We never see or store card numbers.

**Deleting a method.** A method that has transactions cannot be deleted. The database blocks it (`ON DELETE RESTRICT`, ADR-007). The API returns 409 with a clear message. The admin can disable the method instead.

## Not adopted

- **Our own card form.** We would handle card data and fall under much stricter rules (PCI DSS).
- **Live payments.** Not needed for phase 1. Sandbox shows the full flow.
- **Cascading the delete to transactions.** It would erase payment history.

## Consequences

- We can show a real payment flow without real money.
- Webhooks must reach us from the internet. The gateway routes them, and the signature check protects them.
- Stripe may not allow an account from our country. We check this before we build. If it fails, we find another way to get a Stripe sandbox account.
