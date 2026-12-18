# Runbook — Outbox bloquée

## Quand l'utiliser

Les jauges `bankflow_outbox_pending` (et `bankflow_outbox_failed`) du dashboard **Erreurs et DLQ** montent et n'y redescendent pas : des événements s'accumulent dans la table `outbox_events` d'un service producteur, et les consommateurs ne reçoivent plus rien. Voir [ADR-009](../adr/ADR-009-evenements-outbox-consommation.md) et le [runbook monitoring](monitoring.md).

Quatre services ont une outbox : auth-service (`auth_db`), customer-service (`customer_db`), banking-service (`banking_db`) et analytics-fraud-service (`analytics_db`). Le Notification Service n'en a pas (il ne produit pas d'événements).

## 1. Diagnostiquer

Regarder l'outbox du service concerné (exemple banking-service ; adapter base et utilisateur) :

```bash
docker compose exec postgres psql -U banking_user -d banking_db -c \
  "SELECT status, count(*), min(created_at) FROM outbox_events GROUP BY status;"
```

- **`PENDING` qui monte, `next_attempt_at` dans le futur** : publication en échec. Voir les logs du service (`docker compose logs banking-service`) : une panne Kafka est la cause la plus fréquente ; l'outbox retente sans fin, rien à faire manuellement.
- **`FAILED`** : erreur permanente (payload illisible, message trop grand, exception de sérialisation). `last_error` ne contient que le nom de la classe de l'exception. L'événement bloque aussi tous les suivants du même topic et de la même clé, pour garder l'ordre : ils restent `PENDING` sans tentative.
- **`PENDING` ancien avec `attempts` élevé mais Kafka en bonne santé** : investiguer les logs, puis éventuellement relancer comme ci-dessous.

## 2. Remettre un événement en attente

Après correction de la cause (et seulement si `last_error` ne montre pas un payload illisible (classe Jackson) : un tel événement doit être signalé comme un bug, pas relancé) :

```bash
docker compose exec postgres psql -U banking_user -d banking_db -c \
  "SELECT id, event_type, message_key, attempts, last_error FROM outbox_events WHERE status = 'FAILED';"

docker compose exec postgres psql -U banking_user -d banking_db -c \
  "UPDATE outbox_events SET status = 'PENDING', attempts = 0, next_attempt_at = now() WHERE id = '<id>';"
```

L'`OutboxPublisher` le reprend à la seconde suivante. Les événements suivants de la même clé repartent ensuite dans l'ordre.

## 3. Vérifier

- Le nombre d'événements en attente redescend vers 0 :

```bash
docker compose exec postgres psql -U banking_user -d banking_db -c \
  "SELECT count(*) FROM outbox_events WHERE status = 'PENDING';"
```

- Les événements `PUBLISHED` de plus de 7 jours sont supprimés chaque nuit (purge automatique) : leur disparition est normale.
- Les consommateurs rattrapent : le lag des groupes retombe (dashboard **Activité Kafka**, ou `docker compose exec kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 --describe --all-groups`).
- Un doublon possible (service arrêté entre l'accusé Kafka et le marquage) est absorbé côté consommateur (déduplication `processed_events` ou traitement idempotent).
