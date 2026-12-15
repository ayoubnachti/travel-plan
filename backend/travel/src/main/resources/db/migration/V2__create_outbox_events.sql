-- TP-17: Transactional outbox for travel domain events.

CREATE TABLE outbox_events (
    id           uuid         PRIMARY KEY,
    aggregate_id uuid         NOT NULL,
    event_type   varchar(100) NOT NULL,
    payload      jsonb        NOT NULL,
    traceparent  varchar(512),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    published_at timestamptz,

    CONSTRAINT outbox_events_event_type_check
        CHECK (event_type <> '')
);

-- The relay polls unpublished events in creation order.
CREATE INDEX outbox_events_pending_idx
    ON outbox_events (created_at, id)
    WHERE published_at IS NULL;
