-- TP-16: transactional outbox for user's events (ADR-005, docs/user-events.md).
-- Same table as travel's outbox (travel V2 + V3 in one step): one row per event,
-- published_at null = not sent yet, claimed_by + locked_until = a relay's claim.

CREATE TABLE outbox_events (
    id           uuid         PRIMARY KEY,
    aggregate_id uuid         NOT NULL,
    event_type   varchar(100) NOT NULL,
    payload      jsonb        NOT NULL,
    traceparent  varchar(512),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    published_at timestamptz,
    claimed_by   varchar(100),
    locked_until timestamptz,

    CONSTRAINT outbox_events_event_type_check
        CHECK (event_type <> '')
);

-- The relay claims unpublished rows whose claim is free or expired, oldest first.
CREATE INDEX outbox_events_pending_idx
    ON outbox_events (locked_until, created_at, id)
    WHERE published_at IS NULL;
