# Résilience (BF-019)

Scénarios de résilience exécutés par le job `resilience` de la CI (`./mvnw -B -ntp -Presilience
verify -Dgroups=resilience` dans [banking-service](../services/banking-service) et
[notification-service](../services/notification-service)). Chaque classe de test démarre ses
propres conteneurs Testcontainers et simule la panne par une pause Docker du conteneur
(`pauseContainerCmd`), puis sa reprise (`unpauseContainerCmd`) : les ports restent mappés. Ce
groupe est exclu du `verify` par défaut et son échec ne bloque pas la fusion
(`continue-on-error: true`).

## Banking Service

| Scénario | Test | Résultat attendu | Résultat obtenu |
|---|---|---|---|
| BF-019-01 — Kafka suspendu, dépôt | `BankingKafkaPauseResilienceIntegrationTests` | Le dépôt répond 201, l'événement `DepositCompleted` s'accumule dans l'outbox en `PENDING` | à renseigner après la première exécution en CI |
| BF-019-07 — Kafka repris | `BankingKafkaPauseResilienceIntegrationTests` | À la reprise du broker, l'événement accumulé est publié et marqué `PUBLISHED` | à renseigner après la première exécution en CI |
| BF-019-05 — PostgreSQL suspendu puis repris | `BankingPostgresPauseResilienceIntegrationTests` | Pendant la panne, l'API répond une erreur propre (Problem Details, sans trace de pile) ; à la reprise, le dépôt passe, l'événement part et le ledger s'équilibre sans donnée corrompue | à renseigner après la première exécution en CI |
| BF-019-06 — Redémarrage du contexte entre l'écriture et la publication | `BankingOutboxRestartResilienceIntegrationTests` | L'événement écrit dans l'outbox avant l'arrêt est publié après la reprise, exactement une fois | à renseigner après la première exécution en CI |

## Notification Service

| Scénario | Test | Résultat attendu | Résultat obtenu |
|---|---|---|---|
| BF-019-02 — Consommateur arrêté puis relancé | `NotificationConsumerRestartResilienceIntegrationTests` | L'événement publié pendant l'arrêt n'est pas traité sur-le-champ, puis est traité à la relance, sans perte (reprise à l'offset validé) | à renseigner après la première exécution en CI |
| BF-019-03 — Événement reçu deux fois | `NotificationDuplicateEventResilienceIntegrationTests` | Une seule notification est créée pour le client | à renseigner après la première exécution en CI |
| BF-019-04 — Événement invalide | `NotificationInvalidEventResilienceIntegrationTests` | Le message illisible part en DLT et l'événement suivant, valide, est traité | à renseigner après la première exécution en CI |
| BF-019-08 — SMTP suspendu (Mailpit en pause) | `NotificationSmtpPauseResilienceIntegrationTests` | La notification est gardée en attente (essai compté, aucun email) ; à la reprise, elle est envoyée et marquée `SENT` | à renseigner après la première exécution en CI |
