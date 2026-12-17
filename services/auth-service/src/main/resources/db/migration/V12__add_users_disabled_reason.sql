-- Motif de désactivation d'un compte (ADR-008 § 2.6) : NULL si le compte est désactivé
-- sans motif suivi, ONBOARDING_FAILED quand l'ouverture du compte n'a pas abouti.
ALTER TABLE users ADD COLUMN disabled_reason VARCHAR(32);
