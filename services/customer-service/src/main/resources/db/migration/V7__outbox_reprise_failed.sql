-- Les événements bloqués en FAILED par l'ancien comportement (échec transitoire après
-- max-attempts) sont remis en file. FAILED est désormais réservé aux erreurs permanentes.
UPDATE outbox_events
SET status = 'PENDING', attempts = 0, next_attempt_at = now()
WHERE status = 'FAILED'
  AND (last_error IS NULL OR (last_error NOT ILIKE '%jackson%'
      AND last_error NOT ILIKE '%RecordTooLarge%'
      AND last_error NOT ILIKE '%Serialization%'));
