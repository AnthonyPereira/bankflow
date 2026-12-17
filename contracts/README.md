# Contrats d'événements

Contrats Kafka **versionnés indépendamment** des services (section 5.3 du cahier des charges).

- `events/envelope.md` : enveloppe commune (BF-003)
- `events/<EventType>.v<N>.json` : JSON Schema du payload de chaque événement

Ces contrats sont la seule source de vérité : aucune classe Java n'est partagée entre services.

## Topics et événements

| Topic | Producteur | Clé | Événements | Consommateur (group id) |
|---|---|---|---|---|
| `bank.users` | auth-service | `userId` | `UserRegistered` v1 | customer-service (`customer-service`) |
| `bank.customers` | customer-service | `customerId` | `CustomerCreated` v1, `CustomerUpdated` v1 | banking-service (`banking-service`), notification-service (`notification-service`, 0.3.0) |
| `bank.accounts` | banking-service (outbox) | `accountId` | `AccountCreated` v1, `AccountClosed` v1 | analytics-fraud-service (0.4.0) |
| `bank.transactions` | banking-service (outbox) | `accountId` | `DepositCompleted` v1, `WithdrawalCompleted` v1, `OperationCompensated` v1 | notification-service (`notification-service`), analytics-fraud-service (0.4.0) |
| `bank.transfers` | banking-service (outbox) | `sourceAccountId` | `TransferCompleted` v1 | notification-service (`notification-service`), analytics-fraud-service (0.4.0) |

Chaque topic consommé a son Dead Letter Topic `<topic>.DLT` (BF-013), avec le même nombre de partitions.

**Idempotence** : l'Auth Service republie `UserRegistered` pour tous les utilisateurs à chaque démarrage, et le Customer Service peut republier `CustomerCreated`, chaque fois avec un nouvel `eventId`. Les consommateurs de ces événements restent donc idempotents sur la clé métier (`userId`, `customerId`). Voir [ADR-004](../docs/adr/ADR-004-reference-client-banking.md).

Les événements bancaires passent par l'outbox du Banking Service : leur `eventId` est stable, et les consommateurs les dédupliquent sur `eventId` dans leur table `processed_events`. Les montants sont des textes décimaux à deux décimales, jamais des nombres JSON. Voir [ADR-009](../docs/adr/ADR-009-evenements-outbox-consommation.md).

Règles de consommation :

- Un consommateur ignore les champs inconnus du `payload`.
- Un message invalide (illisible, `eventType` ou `eventVersion` inconnu) est journalisé sans son contenu, puis ignoré.
- Deux messages concurrents pour la même clé : la contrainte d'unicité tranche.
- Ordre : un événement client plus ancien que l'état connu est ignoré (`occurredAt`).
