-- Correspondance client <-> utilisateur, alimentée par bank.customers (ADR-009)
CREATE TABLE customer_contacts (
    customer_id  UUID          PRIMARY KEY,
    user_id      UUID,
    updated_at   TIMESTAMPTZ   NOT NULL
);
CREATE UNIQUE INDEX ux_customer_contacts_user_id ON customer_contacts (user_id) WHERE user_id IS NOT NULL;

-- Événements déjà traités par chaque consommateur (BF-013)
CREATE TABLE processed_events (
    event_id       UUID         NOT NULL,
    consumer_name  VARCHAR(64)  NOT NULL,
    processed_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_processed_events PRIMARY KEY (event_id, consumer_name)
);
CREATE INDEX ix_processed_events_processed_at ON processed_events (processed_at);

-- Statistiques journalisées par client, compte, devise, jour et type (BF-014).
-- internal : virement entre deux comptes du même client, exclu des revenus et
-- dépenses quand aucune limite par compte n'est demandée.
CREATE TABLE daily_statistics (
    customer_id      UUID           NOT NULL,
    account_id       UUID           NOT NULL,
    currency         VARCHAR(3)     NOT NULL,
    day              DATE           NOT NULL,
    type             VARCHAR(16)    NOT NULL,
    internal         BOOLEAN        NOT NULL DEFAULT FALSE,
    total            NUMERIC(19,4)  NOT NULL,
    operation_count  BIGINT         NOT NULL,
    CONSTRAINT pk_daily_statistics PRIMARY KEY (customer_id, account_id, currency, day, type, internal),
    CONSTRAINT ck_daily_statistics_type CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER_IN', 'TRANSFER_OUT'))
);
CREATE INDEX ix_daily_statistics_customer_day ON daily_statistics (customer_id, day);
