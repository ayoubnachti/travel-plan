-- TP-107: booking and feedback events are committed with their business rows (ADR-005).
CREATE TABLE outbox_events (
    id           uuid PRIMARY KEY,
    aggregate_id uuid NOT NULL,
    event_type   varchar(100) NOT NULL,
    payload      jsonb NOT NULL,
    traceparent  varchar(512),
    created_at   timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    claimed_by   varchar(100),
    locked_until timestamptz
);

CREATE INDEX outbox_events_pending_idx ON outbox_events (locked_until, created_at, id)
    WHERE published_at IS NULL;
