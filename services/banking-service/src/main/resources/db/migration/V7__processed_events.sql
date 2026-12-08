-- Événements déjà traités par chaque consommateur (BF-013, ADR-009)
CREATE TABLE processed_events (
    event_id       UUID         NOT NULL,
    consumer_name  VARCHAR(64)  NOT NULL,
    processed_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_processed_events PRIMARY KEY (event_id, consumer_name)
);
CREATE INDEX ix_processed_events_processed_at ON processed_events (processed_at);
