-- TP-13: accounts and refresh tokens of the user service (ADR-013, docs/schema.md).

-- One row per account. Roles are stored as text with a CHECK (not a PostgreSQL enum):
-- JPA maps it with @Enumerated(STRING), and a new role later is one CHECK change.
CREATE TABLE users (
    id            uuid         PRIMARY KEY,
    username      varchar(50)  NOT NULL,
    password_hash varchar(100) NOT NULL,
    role          varchar(20)  NOT NULL,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    version       bigint       NOT NULL DEFAULT 0,
    CONSTRAINT users_username_key UNIQUE (username),
    CONSTRAINT users_username_lowercase CHECK (username = lower(username)),
    CONSTRAINT users_role_check CHECK (role IN ('ADMIN', 'TRAVEL_MANAGER', 'TRAVELER'))
);

-- Refresh tokens: only a SHA-256 hash of the token is stored, never the token itself.
-- Each refresh revokes the old row and inserts a new one (rotation). Deleting a user deletes its tokens.
CREATE TABLE refresh_tokens (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash varchar(64) NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    created_at timestamptz NOT NULL,
    CONSTRAINT refresh_tokens_token_hash_key UNIQUE (token_hash)
);

CREATE INDEX refresh_tokens_user_id_idx ON refresh_tokens (user_id);
