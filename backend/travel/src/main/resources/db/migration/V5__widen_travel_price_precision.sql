-- TP-102: Align travel price precision with the API contract.
ALTER TABLE travels
    ALTER COLUMN price TYPE NUMERIC(10, 2);
