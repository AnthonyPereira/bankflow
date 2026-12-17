-- Nouveaux types de notifications pour les revues de virements (ADR-008)
ALTER TABLE notifications DROP CONSTRAINT ck_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT ck_notifications_type CHECK (type IN ('DEPOSIT_COMPLETED', 'WITHDRAWAL_COMPLETED', 'TRANSFER_SENT', 'TRANSFER_RECEIVED', 'TRANSFER_PENDING_REVIEW', 'TRANSFER_REJECTED', 'TRANSFER_VALIDATED'));
