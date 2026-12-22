-- TP-103: subscriptions of Let's Travel L5 (docs/contracts.md sections 4 and 7, docs/schema.md).

-- A booking now has a status and the payment's result, and it is kept after a cancel.
-- Phase 1 rows become CONFIRMED with 0 paid; the defaults stay, so a phase 1 replica still
-- running during a deploy can insert. user_id is null once the user is deleted (the booking
-- stays). One payment pays for one booking, cancelled ones included: payment_id is unique.
-- The foreign key loses ON DELETE CASCADE: deleting a travel_seats row that still has bookings
-- fails, so bookings are never deleted by accident.
ALTER TABLE bookings
    ADD COLUMN status       varchar(16)  NOT NULL DEFAULT 'CONFIRMED',
    ADD COLUMN amount_paid  numeric(8,2) NOT NULL DEFAULT 0,
    ADD COLUMN paid_with    varchar(16),
    ADD COLUMN payment_id   uuid,
    ADD COLUMN cancelled_at timestamptz,
    ALTER COLUMN user_id DROP NOT NULL,
    ADD CONSTRAINT bookings_status_check CHECK (status IN ('PENDING', 'CONFIRMED', 'CANCELLED')),
    ADD CONSTRAINT bookings_amount_paid_check CHECK (amount_paid >= 0),
    ADD CONSTRAINT bookings_paid_with_check CHECK (paid_with IN ('PAYPAL', 'CARD')),
    ADD CONSTRAINT bookings_cancelled_at_check CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL)),
    ADD CONSTRAINT bookings_payment_id_key UNIQUE (payment_id),
    DROP CONSTRAINT bookings_travel_user_key,
    DROP CONSTRAINT bookings_travel_id_fkey,
    ADD CONSTRAINT bookings_travel_id_fkey FOREIGN KEY (travel_id) REFERENCES travel_seats (travel_id);

-- At most one active booking (PENDING or CONFIRMED) per user and travel: a traveler can
-- subscribe again after cancelling. Null user ids never clash (deleted users).
CREATE UNIQUE INDEX bookings_active_travel_user_key
    ON bookings (travel_id, user_id) WHERE status IN ('PENDING', 'CONFIRMED');

-- A small copy of each travel, filled from travel.saved, for reads only (My trips, statistics).
-- The booking rules still read start date, capacity and manager from the travel service.
-- No foreign key from bookings: the copy can arrive after the booking. deleted_at remembers a
-- deleted travel ("deleted wins"); such a row can have empty details, because travel.deleted
-- can arrive before any travel.saved.
CREATE TABLE travel_copies (
    travel_id  uuid PRIMARY KEY,
    version    bigint,
    title      text,
    start_date date,
    end_date   date,
    price      numeric(8,2),
    capacity   integer,
    manager_id uuid,
    deleted_at timestamptz,
    CONSTRAINT travel_copies_complete_check CHECK (deleted_at IS NOT NULL
        OR num_nulls(version, title, start_date, end_date, price, capacity, manager_id) = 0)
);
