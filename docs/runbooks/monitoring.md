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
| `bankflow_transfers_amount_sum` / `_count` | résumé (distribution) | `currency` | Montants des virements exécutés (à la création ou à l'approbation du conseiller) ; montant `BigDecimal` converti en double uniquement pour la mesure, compté après le commit | banking |
| `bankflow_transfers_rejected_total` | compteur | `reason` = `ACCOUNT_NOT_FOUND` \| `CUSTOMER_SUSPENDED` \| `ACCOUNT_CLOSED` \| `DESTINATION_ACCOUNT_NOT_FOUND` \| `SAME_ACCOUNT` \| `CURRENCY_MISMATCH` \| `INSUFFICIENT_FUNDS` | Refus d'un virement à la création (code d'erreur métier, ensemble fermé ; aucun identifiant ni donnée client) | banking |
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
docker compose logs <service> | grep <id>
```

Une panne remontée par un client peut ainsi être suivie de la Gateway jusqu'au consommateur Kafka
qui a traité l'événement correspondant. Aucune donnée personnelle n'est journalisée avec cet
identifiant (BF-020-09).

## Tests

Chaque service a un `MetricsIntegrationTests` (ou équivalent) qui prouve que
`/actuator/prometheus` répond 200 sans jeton et contient les métriques attendues ; la Gateway
prouve que `/api/actuator/prometheus` n'est pas routé (`GatewayIntegrationTests`).

---

Prometheus et Grafana tournent en local dans le profil Docker `monitoring`. Ils
n'ont aucun effet sur le `docker compose up` habituel : ils ne démarrent qu'à
la demande. Aucun code Java n'est partagé : ce ne sont que des images officielles
et des fichiers de configuration.

## Lancer

```bash
docker compose --profile monitoring up -d
```

Arrêter :

```bash
docker compose --profile monitoring down
```

Accès (publiés uniquement sur 127.0.0.1) :

| Outil | URL | Rôle |
|---|---|---|
| Grafana | http://127.0.0.1:3000 | Dashboards |
| Prometheus | http://127.0.0.1:9090 | Interface de requête directe |

Prometheus scrape chaque service Spring Boot sur le réseau Docker interne
(`/actuator/prometheus`), toutes les 15 s, avec une rétention de 3 jours
(rétention courte : donnée de monitoring locale, rien à conserver).

## Dashboards

Quatre dashboards provisionnés dans le dossier `BankFlow`, en lecture seule
(aucune modification possible depuis l'interface) :

| Dashboard | Contenu |
|---|---|
| Santé des services | `up`, mémoire JVM (`jvm_memory_used_bytes`), latence et erreurs HTTP (`http_server_requests_seconds_*`) |
| Activité Kafka | lag de consommation par groupe et par topic (`kafka_consumer_fetch_manager_records_lag`) |
| Transactions | virements par issue (`bankflow_transfers_total{outcome}`), montants des virements exécutés (`bankflow_transfers_amount_sum{currency}`), refus à la création (`bankflow_transfers_rejected_total{reason}`), alertes de fraude par règle (`bankflow_fraud_alerts_total{rule}`) |
| Erreurs et DLQ | messages en DLT (`bankflow_dlt_messages_total{topic}`), outbox en attente et en échec (`bankflow_outbox_pending`, `bankflow_outbox_failed`), notifications en échec (`bankflow_notifications_failed_total`) |

Uniquement des métriques techniques agrégées : aucune donnée par client.

## Politique de sécurité

- **Lecture seule publique** : la connexion anonyme est activée avec le rôle
  `Viewer`, le formulaire de connexion et l'authentification basic de l'API
  sont désactivés, et l'édition est interdite. Explore et l'alerting sont désactivés.
- **Un rôle Viewer anonyme n'est pas une sandbox** : via l'API Grafana, un
  visiteur anonyme peut envoyer n'importe quelle requête PromQL et interroger
  toutes les métriques de Prometheus, pas seulement les dashboards. Avant
  toute exposition publique, il faut limiter le débit au niveau du proxy
  (rate limiting) et maintenir Grafana à jour.
- Le contenu exposé se limite aux métriques techniques agrégées listées
  ci-dessus : **rien de sensible**. Si une métrique métier nominative venait à
  être ajoutée, elle ne doit pas être exposée sur ce Grafana public.
- Le mot de passe admin ne permet pas de se connecter : le formulaire de
  connexion (`GF_AUTH_DISABLE_LOGIN_FORM: "true"`) et l'authentification basic
  (`GF_AUTH_BASIC_ENABLED: "false"`) sont désactivés dans `docker-compose.yml`.
  L'utilisateur admin ne peut donc pas ouvrir de session, même avec
  `GRAFANA_ADMIN_PASSWORD`. La variable sert de mot de passe initial si ces
  réglages sont un jour réactivés ; elle vient du `.env` (`GRAFANA_ADMIN_PASSWORD`,
  valeur d'exemple dans `.env.example`). Le compose n'a **aucune valeur par
  défaut** : sans variable, le script d'entrypoint refuse de démarrer le
  conteneur. En production, le mot de passe vient du `.env` du serveur, jamais
  d'une valeur par défaut ni du dépôt (public). Le compte admin n'est jamais distribué.
- Aucun port n'est publié au-delà de `127.0.0.1`.

## Kafka Streams (règles de fraude, BF-022)

- Jauge `bankflow.streams.state` : 1 si RUNNING ou REBALANCING, 0 sinon (alerter si 0 durablement). Indicateur `/actuator/health/streams` : UNKNOWN (jamais DOWN) hors de ces états, absent du groupe readiness.
- `bankflow.streams.invalid.records{reason=parse|occurred_at}` : messages illisibles ignorés.
- `bankflow.fraud.detections.skipped{reason=too_old}` : détections plus anciennes que `max-detection-age` (24 h), normal lors du premier démarrage d'un nouveau groupe qui relit l'historique.
- Un thread en échec est remplacé automatiquement (`REPLACE_THREAD`). L'état local n'est pas persistant : un nouveau conteneur le reconstruit depuis les topics changelog, ce qui allonge le démarrage.
- Mémoire : RocksDB est borné (cache 16 Mo, 2 write buffers de 4 Mo) ; le conteneur Analytics passe à 768 Mo en production (compose de `deploy-platform`). Voir l'ADR-011.

## Alertes (BF-020-10)

`infra/monitoring/alerts.yml` définit des règles d'alerte Prometheus, chargées par
`rule_files` dans `infra/monitoring/prometheus.yml` et montées en lecture seule dans le
conteneur (`docker-compose.yml`). Elles utilisent exclusivement les métriques listées
ci-dessus ; il n'y a pas d'Alertmanager : les alertes se consultent dans l'interface
Prometheus (`http://127.0.0.1:9090/alerts`).

| Alerte | Expression | Seuil / durée | Gravité |
|---|---|---|---|
| `ServiceInjoignable` | `up == 0` | 1 minute | critical |
| `RetardConsommateurKafkaEleve` | `max by (job, topic) (kafka_consumer_fetch_manager_records_lag) > 500` | 5 minutes | warning |
| `MessagesEnvoyesEnDLT` | `increase(bankflow_dlt_messages_total[15m]) > 0` | immédiate | warning |
| `OutboxQuiSAccumule` | `bankflow_outbox_pending > 100` | 10 minutes | warning |
| `EvenementsOutboxFailed` | `bankflow_outbox_failed > 0` | 5 minutes | critical |
| `NotificationsEnEchec` | `increase(bankflow_notifications_failed_total[15m]) > 0` | immédiate | warning |

Conduite à tenir : voir le runbook correspondant (`outbox-bloquee.md`, `rejeu-dlq.md`,
`reset-offsets.md`) et les journaux du service en faute via le `correlationId`.

## Fichiers

- `infra/monitoring/prometheus.yml` : configuration de scrape.
- `infra/monitoring/alerts.yml` : règles d'alerte Prometheus (BF-020-10).
- `infra/monitoring/grafana/provisioning/` : datasource Prometheus et
  déclaration des dashboards.
- `infra/monitoring/grafana/dashboards/` : les 4 dashboards JSON.
- `docker-compose.yml` : services `prometheus` et `grafana` (profil
  `monitoring`, images épinglées, `mem_limit` 256m chacun).
