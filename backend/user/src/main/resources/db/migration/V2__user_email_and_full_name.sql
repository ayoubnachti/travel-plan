-- TP-16: email and full name on every account (docs/schema.md).
-- The columns start nullable, existing rows are filled, then NOT NULL is set, so V2 also runs
-- on a database that already holds the seeded ADMIN.

ALTER TABLE users
    ADD COLUMN email     varchar(254),
    ADD COLUMN full_name varchar(100);

-- Before TP-16 the only account that can exist is the seeded ADMIN (username `admin`),
-- so it gets admin@travel-plan.local, the same email AdminSeeder gives a fresh database.
-- `username || '@travel-plan.local'` stays unique because usernames are unique.
UPDATE users
SET email     = username || '@travel-plan.local',
    full_name = CASE role WHEN 'ADMIN' THEN 'Administrator' ELSE username END;

ALTER TABLE users
    ALTER COLUMN email SET NOT NULL,
    ALTER COLUMN full_name SET NOT NULL,
    ADD CONSTRAINT users_email_key UNIQUE (email),
    ADD CONSTRAINT users_email_lowercase CHECK (email = lower(email));
