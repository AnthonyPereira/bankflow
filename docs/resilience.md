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
| BF-019-01 — Kafka suspendu, dépôt | `BankingKafkaPauseResilienceIntegrationTests` | Le dépôt répond 201, l'événement `DepositCompleted` s'accumule dans l'outbox en `PENDING` | Réussi en local le 2026-12-18 |
| BF-019-07 — Kafka repris | `BankingKafkaPauseResilienceIntegrationTests` | À la reprise du broker, l'événement accumulé est publié et marqué `PUBLISHED` | Réussi en local le 2026-12-18 |
| BF-019-05 — PostgreSQL suspendu puis repris | `BankingPostgresPauseResilienceIntegrationTests` | Pendant la panne, l'API répond une erreur propre (Problem Details, sans trace de pile) ; à la reprise, le dépôt passe, l'événement part et le ledger s'équilibre sans donnée corrompue | Réussi en local le 2026-12-18 |
| BF-019-06 — Redémarrage du contexte entre l'écriture et la publication | `BankingOutboxRestartResilienceIntegrationTests` | L'événement écrit dans l'outbox avant l'arrêt est publié après la reprise, exactement une fois | Réussi en local le 2026-12-18 |

## Notification Service

| Scénario | Test | Résultat attendu | Résultat obtenu |
|---|---|---|---|
| BF-019-02 — Consommateur arrêté puis relancé | `NotificationConsumerRestartResilienceIntegrationTests` | L'événement publié pendant l'arrêt n'est pas traité sur-le-champ, puis est traité à la relance, sans perte (reprise à l'offset validé) | Réussi en local le 2026-12-18 |
| BF-019-03 — Événement reçu deux fois | `NotificationDuplicateEventResilienceIntegrationTests` | Une seule notification est créée pour le client | Réussi en local le 2026-12-18 |
| BF-019-04 — Événement invalide | `NotificationInvalidEventResilienceIntegrationTests` | Le message illisible part en DLT et l'événement suivant, valide, est traité | Réussi en local le 2026-12-18 |
| BF-019-08 — SMTP suspendu (Mailpit en pause) | `NotificationSmtpPauseResilienceIntegrationTests` | La notification est gardée en attente (essai compté, aucun email) ; à la reprise, elle est envoyée et marquée `SENT` | Réussi en local le 2026-12-18 |

## Concurrence et intégrité (BF-019-09 à 11)

Ces scénarios ne simulent pas de panne d'infrastructure : ils prouvent l'intégrité comptable sous
charge simultanée. Ils font partie du `verify` par défaut et sont vérifiés par la CI.

| Scénario | Test | Résultat attendu | Résultat obtenu |
|---|---|---|---|
| BF-019-09 — Équilibre du ledger, pas de double débit ni crédit | `MoneyConcurrencyIntegrationTests.desDepotsEtRetraitsSimultanesEquilibrentLeLedgerGlobal` ; `TransferConcurrencyIntegrationTests.desVirementsCroisesSimultanesNeSInterbloquentPasEtConserventLaSomme` | Après des opérations simultanées, les soldes restent exacts et les invariants du ledger (somme des écritures égale à la variation des soldes, aucune écriture orpheline) sont respectés | Vérifié par la CI |
| BF-019-10 — Virements simultanés et clés d'idempotence concurrentes | `TransferConcurrencyIntegrationTests.desVirementsCroisesSimultanesNeSInterbloquentPasEtConserventLaSomme` ; `MoneyConcurrencyIntegrationTests.quaranteVirementsSimultanesEntreQuatreComptesConserventLeTotal` ; `MoneyConcurrencyIntegrationTests.vingtRequetesAvecLaMemeCleDidempotenceNeCreeQuUnVirement` | Des virements croisés ne s'interbloquent pas (verrous de comptes pris par identifiant croissant) et 20 requêtes partageant la même clé d'idempotence ne créent qu'un seul virement, toutes réponses identiques | Vérifié par la CI |
| BF-019-11 — Pas de solde négatif | `MoneyConcurrencyIntegrationTests.trenteRetraitsSimultanesSurUnCompteDeCentEnAcceptentExactementDix` ; `TransferConcurrencyIntegrationTests.trenteVirementsSimultanesDeDixDepuisUnCompteDeCentEnAcceptentExactementDix` | Sur 30 opérations de 10 sur un compte de 100, exactement 10 sont acceptées (201) et les autres refusées 409 `INSUFFICIENT_FUNDS` ; le solde final tombe à 0, jamais en dessous | Vérifié par la CI |

## Délais bornés

Une base suspendue ne ferme pas les connexions : sans `socketTimeout` JDBC, une requête reste
bloquée sans fin. Le Banking Service fixe ce délai à 30 s (`application.yaml`), les tests le
raccourcissent. Chaque test de résilience est aussi limité à 3 minutes (`@Timeout`).
