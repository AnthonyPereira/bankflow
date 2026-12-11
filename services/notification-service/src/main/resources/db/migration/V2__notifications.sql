-- Copie locale des adresses email, alimentée par bank.customers (ADR-009)
CREATE TABLE customer_contacts (
    customer_id  UUID          PRIMARY KEY,
    email        VARCHAR(254)  NOT NULL,
    demo         BOOLEAN       NOT NULL DEFAULT FALSE,
    updated_at   TIMESTAMPTZ   NOT NULL
);

CREATE TABLE notifications (
    id               UUID           PRIMARY KEY,
    customer_id      UUID           NOT NULL,
    event_id         UUID           NOT NULL,
    type             VARCHAR(32)    NOT NULL,
    subject          VARCHAR(200)   NOT NULL,
    content          VARCHAR(2000)  NOT NULL,
    status           VARCHAR(16)    NOT NULL,
    attempts         INTEGER        NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ    NOT NULL,
    read_at          TIMESTAMPTZ,
    created_at       TIMESTAMPTZ    NOT NULL,
    sent_at          TIMESTAMPTZ,
    CONSTRAINT uq_notifications_event_customer UNIQUE (event_id, customer_id),
    CONSTRAINT ck_notifications_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT ck_notifications_type CHECK (type IN ('DEPOSIT_COMPLETED', 'WITHDRAWAL_COMPLETED', 'TRANSFER_SENT', 'TRANSFER_RECEIVED'))
);
CREATE INDEX ix_notifications_customer_created ON notifications (customer_id, created_at DESC);
CREATE INDEX ix_notifications_pending ON notifications (next_attempt_at) WHERE status = 'PENDING';

-- Événements déjà traités par chaque consommateur (BF-013)
CREATE TABLE processed_events (
    event_id       UUID         NOT NULL,
    consumer_name  VARCHAR(64)  NOT NULL,
    processed_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_processed_events PRIMARY KEY (event_id, consumer_name)
);
CREATE INDEX ix_processed_events_processed_at ON processed_events (processed_at);
