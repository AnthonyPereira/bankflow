-- userId du client, pour retrouver ses notifications à partir du JWT (BF-012-09)
ALTER TABLE customer_contacts ADD COLUMN user_id UUID;
CREATE UNIQUE INDEX ux_customer_contacts_user_id ON customer_contacts (user_id) WHERE user_id IS NOT NULL;
-- Compteur de non-lues
CREATE INDEX ix_notifications_customer_unread ON notifications (customer_id) WHERE read_at IS NULL;
