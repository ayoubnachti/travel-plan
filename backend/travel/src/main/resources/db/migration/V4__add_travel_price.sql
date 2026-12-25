-- TP-102: Existing travels have no price yet; preserve them with a zero price.
ALTER TABLE travels
    ADD COLUMN price NUMERIC(8, 2) NOT NULL DEFAULT 0,
    ADD CONSTRAINT travels_price_check CHECK (price >= 0 AND price <= 100000);
