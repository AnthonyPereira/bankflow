-- Transactional Outbox des événements métier (BF-011, ADR-009)
CREATE TABLE outbox_events (
    id               UUID          PRIMARY KEY,
    aggregate_type   VARCHAR(32)   NOT NULL,
    aggregate_id     UUID          NOT NULL,
    event_type       VARCHAR(64)   NOT NULL,
    event_version    INTEGER       NOT NULL,
    topic            VARCHAR(64)   NOT NULL,
    message_key      VARCHAR(64)   NOT NULL,
    payload          JSONB         NOT NULL,
    status           VARCHAR(16)   NOT NULL,
    attempts         INTEGER       NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ   NOT NULL,
    last_error       VARCHAR(500),
    occurred_at      TIMESTAMPTZ   NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL,
    published_at     TIMESTAMPTZ,
    CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED'))
);
-- Le publisher lit les événements à envoyer, la purge les événements publiés anciens
CREATE INDEX ix_outbox_events_pending ON outbox_events (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX ix_outbox_events_published ON outbox_events (published_at) WHERE status = 'PUBLISHED';
