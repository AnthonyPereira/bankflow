# Runbook monitoring (BF-020)

Chaque service expose Prometheus sur son propre port, sans jeton : la Gateway ne route pas
`/actuator` (une requête `GET /api/actuator/prometheus` répond 404 et n'est jamais relayée).
Prometheus scrape directement chaque service.

- `/actuator/health` : public, détails masqués (`show-details: never` en base et en prod-sim ;
  le profil `dev` local garde `always` pour le débogage).
- `/actuator/prometheus` : public (scrapé par Prometheus, qui n'a pas de JWT).
- `info` n'est plus exposé.
- La sonde de disponibilité (`readiness`) inclut la base de données (indicateur par défaut, actif)
  et l'état applicatif.
- Sonde Kafka `kafka` (services utilisant Kafka, pas la Gateway) : `AdminClient.describeCluster`
  avec un délai de deux secondes ; un seul client pour la vie du service.

## Métriques techniques

Noms produits par Micrometer et la bibliothèque cliente Kafka ; consommés par les dashboards :

- `jvm_*` : mémoire, threads, GC (JVM).
- `kafka_consumer_fetch_manager_records_lag` : retard des consumer groups, par topic et partition
  (métriques du client Kafka liées automatiquement à Micrometer par Spring Boot).

## Métriques métier (noms figés)

| Métrique Prometheus | Type | Tags | Signification | Service(s) |
|---|---|---|---|---|
| `bankflow_transfers_total` | compteur | `outcome` = `completed` \| `pending_review` \| `rejected` | Virements : à la création (`completed` immédiat ou `pending_review`), puis à la décision du conseiller (`completed` ou `rejected` pour un virement en revue) | banking |
| `bankflow_outbox_pending` | jauge | — | Lignes `PENDING` de l'outbox, valeur recalculée au plus toutes les 15 s | auth, customer, banking, analytics-fraud |
| `bankflow_outbox_failed` | jauge | — | Lignes `FAILED` de l'outbox (échec définitif), même cache de 15 s | auth, customer, banking, analytics-fraud |
| `bankflow_dlt_messages_total` | compteur | `topic` (topic DLT de destination, ex. `bank.users.DLT`) | Chaque message envoyé en Dead Letter Topic par le gestionnaire d'erreurs Kafka | auth, customer, banking, notification, analytics-fraud |
| `bankflow_notifications_failed_total` | compteur | — | Email abandonné après épuisement des tentatives | notification |
| `bankflow_fraud_alerts_total` | compteur | `rule` = `HIGH_AMOUNT` \| `RAPID_SUCCESSION` \| `CUMULATIVE_AMOUNT` | Chaque alerte de fraude créée | analytics-fraud |

Aucun label ne contient d'identifiant client ou de donnée personnelle : les compteurs sont
agrégés, le détail reste en base.

## Suivre un correlationId (BF-020-07, BF-020-08)

Chaque requête porte un identifiant de corrélation qui relie toutes les lignes de journal d'une
même opération, d'un service à l'autre et jusqu'aux traitements Kafka :

1. **Naissance** : la Gateway lit l'en-tête `X-Correlation-Id` ou en génère un (UUID), le met dans
   le MDC, le transmet aux services en aval et le renvoie dans la réponse (`filter/CorrelationIdFilter`).
2. **HTTP en aval** : chaque service reprend l'en-tête dans le MDC (`infrastructure/web/CorrelationIdFilter`),
   le renvoie dans la réponse et nettoie le MDC en fin de requête. En profil `prod-sim`, les logs
   console sont en JSON (ECS) et chaque ligne porte le champ MDC `correlationId` ; le Banking
   Service ajoute aussi `transactionId` pendant le traitement d'une opération ou d'un virement.
3. **Vers Kafka** : à l'écriture d'un événement, l'outbox conserve le correlationId de la requête
   d'origine (colonne `correlation_id` de `outbox_events`) ; l'`OutboxPublisher` l'ajoute en en-tête
   Kafka `correlationId` (valeur du MDC si présente, sinon celle conservée, sinon l'identifiant de
   l'événement).
4. **Consommation** : l'intercepteur (`infrastructure/kafka/CorrelationIdInterceptor`) remet
   l'en-tête dans le MDC pendant le traitement du message et le retire ensuite.

**Procédure** : relever le `correlationId` de la réponse HTTP (ou du log d'erreur de la Gateway),
puis le chercher dans les logs JSON des six services :

```bash
grep '"correlationId":"<id>"' services/<service>/logs/*.log
```

Une panne remontée par un client peut ainsi être suivie de la Gateway jusqu'au consommateur Kafka
qui a traité l'événement correspondant. Aucune donnée personnelle n'est journalisée avec cet
identifiant (BF-020-09).

## Tests

Chaque service a un `MetricsIntegrationTests` (ou équivalent) qui prouve que
`/actuator/prometheus` répond 200 sans jeton et contient les métriques attendues ; la Gateway
prouve que `/api/actuator/prometheus` n'est pas routé (`GatewayIntegrationTests`).
