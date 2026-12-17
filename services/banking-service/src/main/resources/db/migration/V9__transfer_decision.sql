-- Motif de refus d'un virement en attente de revue (ADR-008, section 2.2 étape 5) :
-- texte libre saisi par le conseiller, sans limite métier au-delà de 280 caractères
ALTER TABLE transfers ADD COLUMN rejection_reason VARCHAR(280);
