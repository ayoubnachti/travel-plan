-- TP-17: Support safe outbox claiming across multiple travel replicas.

ALTER TABLE outbox_events
    ADD COLUMN claimed_by varchar(100),
    ADD COLUMN locked_until timestamptz;

DROP INDEX outbox_events_pending_idx;

CREATE INDEX outbox_events_pending_idx
    ON outbox_events (locked_until, created_at, id)
    WHERE published_at IS NULL;
