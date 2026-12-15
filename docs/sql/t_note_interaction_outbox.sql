-- PostgreSQL. Run before enabling the new producers. If databases are separate,
-- put the outbox in the note database and the inbox in the count database.
CREATE TABLE IF NOT EXISTS t_note_interaction_outbox (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id VARCHAR(36) NOT NULL UNIQUE,
    user_id BIGINT NOT NULL,
    note_id BIGINT NOT NULL,
    is_like BOOLEAN NOT NULL,
    destination TEXT NOT NULL,
    body TEXT NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_retry_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_interaction_outbox_order
    ON t_note_interaction_outbox (user_id, note_id, is_like, id);
CREATE INDEX IF NOT EXISTS idx_interaction_outbox_due
    ON t_note_interaction_outbox (next_retry_time, id) WHERE attempts < 10;

CREATE TABLE IF NOT EXISTS t_note_interaction_inbox (
    event_id VARCHAR(36) PRIMARY KEY,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
