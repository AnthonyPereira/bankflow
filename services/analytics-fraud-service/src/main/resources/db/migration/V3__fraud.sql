-- Alertes de fraude (BF-015) et revues de virements bloqués (ADR-008, section 2.2)
CREATE TABLE fraud_alerts (
    id           UUID          PRIMARY KEY,
    transfer_id  UUID,
    customer_id  UUID          NOT NULL,
    rule_code    VARCHAR(32)   NOT NULL,
    severity     VARCHAR(16)   NOT NULL,
    description  VARCHAR(280)  NOT NULL,
    status       VARCHAR(16)   NOT NULL,
    demo         BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_fraud_alerts_status CHECK (status IN ('OPEN', 'REVIEWED', 'DISMISSED'))
);
CREATE INDEX ix_fraud_alerts_customer ON fraud_alerts (customer_id, created_at);

-- Demande de revue d'un virement au-dessus du seuil, consommée depuis
-- bank.transfer-reviews (ADR-008) : la décision de l'administrateur est atomique.
CREATE TABLE transfer_reviews (
    id                       UUID           PRIMARY KEY,
    transfer_id              UUID           UNIQUE NOT NULL,
    source_account_id        UUID           NOT NULL,
    source_customer_id       UUID           NOT NULL,
    destination_account_id   UUID           NOT NULL,
    destination_customer_id  UUID           NOT NULL,
    amount                   NUMERIC(19,4)  NOT NULL,
    currency                 VARCHAR(3)     NOT NULL,
    demo                     BOOLEAN        NOT NULL DEFAULT FALSE,
    status                   VARCHAR(16)    NOT NULL,
    reason                   VARCHAR(280),
    requested_at             TIMESTAMPTZ    NOT NULL,
    decided_at               TIMESTAMPTZ,
    decided_by               UUID,
    CONSTRAINT ck_transfer_reviews_status CHECK (status IN ('OPEN', 'APPROVED', 'REJECTED'))
);
CREATE INDEX ix_transfer_reviews_status ON transfer_reviews (status, requested_at);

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
