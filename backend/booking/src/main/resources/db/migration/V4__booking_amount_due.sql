-- TP-105: paid subscriptions of Let's Travel L7 (docs/contracts.md sections 4 and 5, docs/schema.md).

-- The travel's price when the place was taken, sent to payment's capture. A retry of a PENDING
-- booking must send the same amount, and the travel's price can change in the meantime.
-- amount_paid can't hold it: the contract says it is 0 while PENDING. Null for bookings without
-- a payment. Internal only: never in an API answer.
ALTER TABLE bookings
    ADD COLUMN amount_due numeric(8,2);
