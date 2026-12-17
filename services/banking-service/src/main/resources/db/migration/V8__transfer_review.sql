-- Virements en attente de revue (ADR-008, section 2.2 étapes 1-2) : réservation des fonds
ALTER TABLE accounts ADD COLUMN held_amount NUMERIC(19,4) NOT NULL DEFAULT 0;
ALTER TABLE accounts ADD CONSTRAINT accounts_held_amount
    CHECK (held_amount >= 0 AND held_amount <= balance);

-- Le statut PENDING_REVIEW s'ajoute aux statuts existants
ALTER TABLE transfers DROP CONSTRAINT transfers_status_check;
ALTER TABLE transfers ADD CONSTRAINT transfers_status_check
    CHECK (status IN ('PENDING', 'COMPLETED', 'REJECTED', 'PENDING_REVIEW'));
