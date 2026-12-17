-- Saga de bienvenue (ADR-008, section 2.6) : état local du Banking Service,
-- une ligne par saga, créée quand le compte de bienvenue est ouvert.
CREATE TABLE welcome_accounts (
    saga_id              UUID PRIMARY KEY,
    customer_id          UUID        NOT NULL REFERENCES customer_refs (customer_id),
    account_id           UUID,
    bonus_transaction_id UUID,
    cancelled            BOOLEAN     NOT NULL DEFAULT FALSE,
    CONSTRAINT welcome_accounts_unique_customer UNIQUE (customer_id)
);
