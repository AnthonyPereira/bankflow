-- Saga d'initialisation client orchestrée depuis ce service (BF-021-01, ADR-010)
CREATE TABLE onboarding_sagas (
    id          UUID         PRIMARY KEY,
    customer_id UUID         NOT NULL UNIQUE,
    user_id     UUID         NOT NULL,
    state       VARCHAR(32)  NOT NULL,
    attempts    INTEGER      NOT NULL DEFAULT 0,
    updated_at  TIMESTAMPTZ  NOT NULL
);
-- La tâche planifiée cherche les sagas non terminales sans progrès
CREATE INDEX ix_onboarding_sagas_updated_at ON onboarding_sagas (updated_at);
