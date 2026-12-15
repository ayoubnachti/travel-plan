-- TP-18: bookings of the booking service (ADR-002, ADR-005, ADR-007, docs/schema.md).

-- One row per travel that has (or had) bookings. Capacity is not stored here: it is read from
-- the travel service on each booking. "booked" is the number of bookings; adding a traveler
-- locks this row (SELECT ... FOR UPDATE), so two requests can't take the last place together.
CREATE TABLE travel_seats (
    travel_id uuid    PRIMARY KEY,
    booked    integer NOT NULL DEFAULT 0,
    CONSTRAINT travel_seats_booked_not_negative CHECK (booked >= 0)
);

-- One row per traveler on a travel. travel_id and user_id are ids from the travel and user
-- services (no cross-database foreign key). Deleting a travel_seats row deletes that travel's
-- bookings: the travel.deleted consumer deletes one row.
CREATE TABLE bookings (
    id         uuid        PRIMARY KEY,
    travel_id  uuid        NOT NULL REFERENCES travel_seats (travel_id) ON DELETE CASCADE,
    user_id    uuid        NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT bookings_travel_user_key UNIQUE (travel_id, user_id)
);

-- user.deleted (TP-16 part 2) finds a user's bookings by user_id.
CREATE INDEX bookings_user_id_idx ON bookings (user_id);

-- Events already handled (ADR-005): RabbitMQ can deliver a message twice; the consumer inserts
-- the event id in the same transaction as its work, so a second delivery is a no-op.
CREATE TABLE processed_events (
    event_id     uuid        PRIMARY KEY,
    processed_at timestamptz NOT NULL
);
