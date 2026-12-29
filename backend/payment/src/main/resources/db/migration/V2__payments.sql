-- TP-105 (L7): payments through PayPal (docs/contracts.md section 5).

-- CARD is a second method, processed by PayPal with the same account and keys.
ALTER TABLE payment_methods DROP CONSTRAINT payment_methods_provider_check;
ALTER TABLE payment_methods ADD CONSTRAINT payment_methods_provider_check
    CHECK (provider IN ('STRIPE', 'PAYPAL', 'CARD'));

-- Both methods exist without an admin creating them. A row that is already there keeps its
-- name and its switch.
INSERT INTO payment_methods (id, provider, display_name, available, enabled, created_at, updated_at)
VALUES (gen_random_uuid(), 'PAYPAL', 'PayPal', true, true, now(), now()),
       (gen_random_uuid(), 'CARD', 'Card', true, true, now(), now())
ON CONFLICT (provider) DO NOTHING;

-- TP-21 stand-in for payment history: nothing in the app writes it. payments replaces it.
DROP TABLE payment_method_references;

-- One row per PayPal order. The capture columns (booking_id, paypal_capture_id, paid_with) are
-- filled by step 2 of TP-105.
CREATE TABLE payments (
    id                uuid          PRIMARY KEY,
    user_id           uuid          NOT NULL,
    travel_id         uuid          NOT NULL,
    payment_method_id uuid          NOT NULL,
    method            varchar(16)   NOT NULL,
    amount            numeric(8, 2) NOT NULL,
    currency          varchar(3)    NOT NULL,
    status            varchar(16)   NOT NULL,
    paypal_order_id   varchar(64)   NOT NULL,
    booking_id        uuid,
    paypal_capture_id varchar(64),
    paid_with         varchar(16),
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,

    CONSTRAINT payments_method_fk
        FOREIGN KEY (payment_method_id)
        REFERENCES payment_methods (id)
        ON DELETE RESTRICT,
    CONSTRAINT payments_method_check
        CHECK (method IN ('PAYPAL', 'CARD')),
    CONSTRAINT payments_amount_check
        CHECK (amount > 0),
    CONSTRAINT payments_status_check
        CHECK (status IN ('CREATED', 'CAPTURED', 'REFUSED', 'REFUNDED', 'CLOSED')),
    CONSTRAINT payments_paid_with_check
        CHECK (paid_with IS NULL OR paid_with IN ('PAYPAL', 'CARD')),
    CONSTRAINT payments_paypal_order_id_key
        UNIQUE (paypal_order_id),
    CONSTRAINT payments_booking_id_key
        UNIQUE (booking_id),
    CONSTRAINT payments_paypal_capture_id_key
        UNIQUE (paypal_capture_id)
);

CREATE INDEX payments_payment_method_idx
    ON payments (payment_method_id);
