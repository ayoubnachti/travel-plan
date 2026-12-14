-- TP-20: Travel schema (ADR-002, ADR-007).

CREATE TABLE travels (
    id UUID PRIMARY KEY,
    title TEXT NOT NULL,
    description TEXT,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    duration_days INTEGER GENERATED ALWAYS AS
        (end_date - start_date + 1) STORED,
    capacity INTEGER NOT NULL,
    manager_id UUID NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,

    CONSTRAINT travels_dates_check
        CHECK (end_date >= start_date),

    CONSTRAINT travels_capacity_check
        CHECK (capacity > 0)
);

CREATE TABLE destinations (
    id UUID PRIMARY KEY,
    travel_id UUID NOT NULL,
    name TEXT NOT NULL,

    CONSTRAINT destinations_travel_fk
        FOREIGN KEY (travel_id)
        REFERENCES travels (id)
        ON DELETE CASCADE
);

CREATE TABLE activities (
    id UUID PRIMARY KEY,
    travel_id UUID NOT NULL,
    type TEXT NOT NULL,
    name TEXT NOT NULL,

    CONSTRAINT activities_travel_fk
        FOREIGN KEY (travel_id)
        REFERENCES travels (id)
        ON DELETE CASCADE
);

CREATE TABLE accommodations (
    id UUID PRIMARY KEY,
    travel_id UUID NOT NULL,
    type TEXT NOT NULL,
    name TEXT NOT NULL,

    CONSTRAINT accommodations_travel_fk
        FOREIGN KEY (travel_id)
        REFERENCES travels (id)
        ON DELETE CASCADE
);

CREATE TABLE transports (
    id UUID PRIMARY KEY,
    travel_id UUID NOT NULL,
    type TEXT NOT NULL,
    name TEXT NOT NULL,

    CONSTRAINT transports_travel_fk
        FOREIGN KEY (travel_id)
        REFERENCES travels (id)
        ON DELETE CASCADE
);

CREATE INDEX travels_manager_id_idx
    ON travels (manager_id);

CREATE INDEX destinations_travel_id_idx
    ON destinations (travel_id);

CREATE INDEX activities_travel_id_idx
    ON activities (travel_id);

CREATE INDEX accommodations_travel_id_idx
    ON accommodations (travel_id);

CREATE INDEX transports_travel_id_idx
    ON transports (travel_id);
