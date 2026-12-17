-- Corrélation des événements publiés avec la requête d'origine (BF-020-08)
ALTER TABLE outbox_events ADD COLUMN correlation_id VARCHAR(64);
