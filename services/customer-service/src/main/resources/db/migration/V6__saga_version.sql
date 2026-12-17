-- Verrou optimiste des sagas d'initialisation (ADR-010) : la tâche planifiée ne doit pas
-- écraser une saga passée COMPLETED entre-temps.
ALTER TABLE onboarding_sagas ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
