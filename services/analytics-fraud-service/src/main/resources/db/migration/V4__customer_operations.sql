-- Historique des opérations par client, alimenté par les événements déjà consommés
-- de bank.transactions et bank.transfers (BF-015) : sert aux règles de fraude fenêtrées.
-- operation_id est l'identifiant de l'événement source : un rejeu ne duplique rien.
CREATE TABLE customer_operations (
    operation_id  UUID           PRIMARY KEY,
    customer_id   UUID           NOT NULL,
    kind          VARCHAR(16)    NOT NULL,
    amount        NUMERIC(19,4)  NOT NULL,
    currency      VARCHAR(3)     NOT NULL,
    occurred_at   TIMESTAMPTZ    NOT NULL,
    CONSTRAINT ck_customer_operations_kind CHECK (kind IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT'))
);
CREATE INDEX ix_customer_operations_customer ON customer_operations (customer_id, occurred_at);

-- Client de démonstration ou non, pour que demo.admin voie les alertes de ses clients
ALTER TABLE customer_contacts ADD COLUMN demo BOOLEAN NOT NULL DEFAULT FALSE;
