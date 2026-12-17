-- TP-21: payment method records (ADR-014, ADR-020).

CREATE TABLE payment_methods (
    id           uuid        PRIMARY KEY,
    provider     varchar(20) NOT NULL,
    display_name varchar(100) NOT NULL,
    available    boolean     NOT NULL,
    enabled      boolean     NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,

    CONSTRAINT payment_methods_provider_check
        CHECK (provider IN ('STRIPE', 'PAYPAL')),
    CONSTRAINT payment_methods_provider_key
        UNIQUE (provider),
    CONSTRAINT payment_methods_stripe_unavailable_check
        CHECK (provider <> 'STRIPE' OR available = false)
);

-- Minimal reference table for TP-21. Future transaction records can share this
-- relationship. ON DELETE RESTRICT keeps a method with references from deletion.
CREATE TABLE payment_method_references (
    id                uuid        PRIMARY KEY,
    payment_method_id uuid        NOT NULL,
    created_at        timestamptz NOT NULL,

    CONSTRAINT payment_method_references_method_fk
        FOREIGN KEY (payment_method_id)
        REFERENCES payment_methods (id)
        ON DELETE RESTRICT
);

CREATE INDEX payment_method_references_method_idx
    ON payment_method_references (payment_method_id);
