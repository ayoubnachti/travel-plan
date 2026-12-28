-- L8 feedback and reports. Rows are retained as part of the booking service's audit history.
CREATE TABLE feedback (
    id uuid PRIMARY KEY,
    travel_id uuid NOT NULL,
    user_id uuid NOT NULL,
    rating integer NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment text CHECK (comment IS NULL OR length(comment) <= 2000),
    created_at timestamptz NOT NULL,
    CONSTRAINT feedback_user_travel_key UNIQUE (user_id, travel_id)
);
CREATE INDEX feedback_travel_created_idx ON feedback (travel_id, created_at DESC);

CREATE TABLE reports (
    id uuid PRIMARY KEY,
    reporter_id uuid NOT NULL,
    target_type varchar(16) NOT NULL CHECK (target_type IN ('TRAVEL', 'MANAGER', 'TRAVELER')),
    target_id uuid NOT NULL,
    reason text NOT NULL CHECK (length(trim(reason)) BETWEEN 1 AND 2000),
    created_at timestamptz NOT NULL,
    CONSTRAINT reports_reporter_target_key UNIQUE (reporter_id, target_type, target_id)
);
CREATE INDEX reports_created_idx ON reports (created_at DESC);
