# Runbook — Reset d'offsets Kafka

## Quand l'utiliser

Un consumer group doit relire un topic depuis le début (par exemple pour reconstruire une projection perdue, comme `customer_refs` ou `customer_contacts`), ou sauter un arriéré (un message invalide part seul en DLT : voir [rejeu-dlq.md](rejeu-dlq.md)). Les topics gardent 30 jours (90 pour `bank.fraud-alerts`).

**Attention** : Kafka refuse de réinitialiser un groupe actif. Arrêter d'abord le service consommateur (`docker compose stop <service>`), puis le relancer après le reset. `to-latest` et `shift-by` positif abandonnent définitivement les messages sautés.

## Consumer groups

| Group | Service | Topics consommés |
|---|---|---|
| `customer-service` | customer-service | `bank.users`, `bank.onboarding-replies` |
| `banking-service` | banking-service | `bank.customers`, `bank.onboarding-commands`, `bank.transfer-decisions` |
| `notification-service` | notification-service | `bank.customers`, `bank.transactions`, `bank.transfers`, `bank.transfer-reviews`, `bank.transfer-outcomes`, `bank.fraud-alerts` |
| `analytics-fraud-service` | analytics-fraud-service | `bank.customers`, `bank.transactions`, `bank.transfers`, `bank.transfer-reviews`, `bank.transfer-outcomes` |
| `auth-service` | auth-service | `bank.onboarding-failures` |

Le groupe `analytics-fraud-streams` (application Kafka Streams, BF-022) a aussi des topics internes et un état local : voir la section 4.

## 1. Regarder l'état

```bash
docker compose exec kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server kafka:29092 --describe --group notification-service
```

`LAG` donne le retard par topic et partition.

## 2. Simuler puis appliquer

`--reset-offsets` exige `--dry-run` ou `--execute`. Toujours simuler d'abord :

```bash
# Relire tout le topic disponible
docker compose exec kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server kafka:29092 --group notification-service \
  --topic bank.transactions --reset-offsets to-earliest --dry-run

# Puis appliquer
docker compose exec kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server kafka:29092 --group notification-service \
  --topic bank.transactions --reset-offsets to-earliest --execute
```

Autres cibles utiles : `to-latest` (sauter tout l'arriéré), `to-offset <n>`, `to-datetime <ISO>` (par exemple `2026-12-18T00:00:00.000`), `shift-by <n>` (positif ou négatif), `by-duration <durée>` (par exemple `PT1H`).

## 3. Relancer et vérifier

```bash
docker compose start notification-service
```

- Le group consomme de nouveau : `--describe` montre le `LAG` qui descend.
- **Un rejeu ne reconstruit pas tout seul.** Les événements déjà notés dans `processed_events` sont ignorés. `customer_contacts` (notification et analytics) n'utilise pas cette table et se reconstruit avec le seul reset. Pour reconstruire `customer_refs` (banking-service) ou les statistiques (`daily_statistics`), il faut aussi effacer les marques du consommateur, service arrêté et après une [sauvegarde](sauvegardes.md) :

```bash
# customer_refs
docker compose exec postgres psql -U banking_user -d banking_db -c \
  "DELETE FROM processed_events WHERE consumer_name = 'banking-service';"

# Statistiques : les totaux sont cumulés, vider la table en même temps que les marques
docker compose exec postgres psql -U analytics_user -d analytics_db -c \
  "BEGIN; TRUNCATE daily_statistics; DELETE FROM processed_events WHERE consumer_name = 'analytics-fraud-service'; COMMIT;"
```

  Réinitialiser ensuite `bank.customers` (groupe `banking-service`), ou `bank.transactions` et `bank.transfers` (groupe `analytics-fraud-service`). Ce qui est sorti de la rétention des topics est définitivement perdu.
- **Doublons possibles.** `processed_events` est purgée après 30 jours, et Kafka supprime les messages par segments : un topic peut encore contenir des messages plus anciens que sa rétention. Rejoués, ils ne sont plus reconnus (les statistiques les compteraient deux fois ; une notification déjà présente viole une contrainte d'unicité et part en DLT).
- **Notifications** : un événement jamais traité crée une notification et un email, même ancien. Les alertes de fraude de plus de 7 jours sont ignorées (`fraud-alert-max-age`).

## 4. Kafka Streams (`analytics-fraud-streams`)

La seconde application, `analytics-stats-streams` (statistiques du jour), se réinitialise de la même façon avec `--application-id analytics-stats-streams` ; ses chiffres sont alors recalculés depuis les topics.

Pour recalculer les fenêtres de fraude depuis le début des topics :

```bash
docker compose stop analytics-fraud-service
docker compose exec kafka /opt/kafka/bin/kafka-streams-application-reset.sh \
  --bootstrap-server kafka:29092 --application-id analytics-fraud-streams \
  --input-topics bank.transactions,bank.transfers
# L'état RocksDB vit dans le conteneur : le recréer
docker compose --profile apps up -d --force-recreate --no-deps analytics-fraud-service
```

L'outil remet les offsets au début et supprime les topics internes (repartition et changelog). Les détections plus anciennes que `max-detection-age` (24 h) sont ignorées et les alertes déjà créées ne sont pas recréées ([ADR-011](../adr/ADR-011-kafka-streams-regles-fenetrees.md)).
