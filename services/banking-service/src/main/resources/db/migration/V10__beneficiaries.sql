CREATE TABLE beneficiaries (
    id          UUID PRIMARY KEY,
    customer_id UUID        NOT NULL REFERENCES customer_refs (customer_id),
    label       VARCHAR(80) NOT NULL,
    iban        VARCHAR(34) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT beneficiaries_unique_customer_iban UNIQUE (customer_id, iban)
);
CREATE INDEX ix_beneficiaries_customer ON beneficiaries (customer_id);
