# Topics Kafka

Le schéma des flux est dans [flux-evenements.md](flux-evenements.md).

Les topics sont créés par le conteneur `kafka-init`, qui exécute [`infra/kafka/create-topics.sh`](../../infra/kafka/create-topics.sh). La création automatique est désactivée sur le broker : un topic absent de ce script n'existe pas.

## Configuration

| Topic | Partitions | Réplication | Rétention | `cleanup.policy` | Clé de message | Producteur |
|---|---|---|---|---|---|---|
| `bank.users` | 3 | 1 | 30 jours | `delete` | `userId` | Auth Service |
| `bank.customers` | 3 | 1 | 30 jours | `delete` | `customerId` | Customer Service |
| `bank.accounts` | 6 | 1 | 30 jours | `delete` | `accountId` | Banking Service |
| `bank.transfers` | 6 | 1 | 30 jours | `delete` | `sourceAccountId` | Banking Service |
| `bank.transfer-reviews` | 6 | 1 | 30 jours | `delete` | `sourceAccountId` | Banking Service |
| `bank.transfer-decisions` | 6 | 1 | 30 jours | `delete` | `transferId` | Analytics & Fraud Service |
| `bank.transfer-outcomes` | 6 | 1 | 30 jours | `delete` | `sourceAccountId` | Banking Service |
| `bank.transactions` | 6 | 1 | 30 jours | `delete` | `accountId` | Banking Service |
| `bank.fraud-alerts` | 3 | 1 | 90 jours | `delete` | `customerId` | Analytics & Fraud Service |
| `bank.onboarding-commands` | 6 | 1 | 30 jours | `delete` | `customerId` | Customer Service |
| `bank.onboarding-replies` | 6 | 1 | 30 jours | `delete` | `customerId` | Banking Service |
| `bank.onboarding-failures` | 6 | 1 | 30 jours | `delete` | `userId` | Customer Service |
| `<topic>.DLT` (un par topic) | comme le topic | 1 | comme le topic | `delete` | celle du message d'origine | Consommateur en échec (BF-013) |

## Justification des choix

- **Partitions :** les topics bancaires ont 6 partitions, car ils portent le plus de trafic. Le nombre de partitions fixe le parallélisme maximal d'un consumer group.
- **Clé de message :** tous les messages d'une même clé vont dans la même partition. L'ordre est donc garanti par compte ou par client, et seulement à ce niveau.
- **Réplication à 1 :** l'environnement n'a qu'un seul broker. Un cluster répliqué est étudié dans l'[ADR-012](../adr/ADR-012-kafka-multi-broker.md).
- **`min.insync.replicas=1` :** cette valeur est imposée par la réplication à 1. Avec `acks=all`, le broker confirme l'écriture dès que son unique réplique l'a enregistrée.
- **`cleanup.policy=delete` :** les événements décrivent des faits passés. Ils ne sont pas compactés, pour que chaque événement reste consultable pendant la rétention.
- **Dead Letter Topics :** un message que le consommateur ne peut pas traiter (illisible, invalide, ou en échec après les tentatives) y est republié avec des en-têtes de diagnostic, dans la partition de même numéro. Ils ont donc autant de partitions que le topic d'origine. Le rejeu est décrit dans le runbook de la DLQ.
- **`bank.transfer-reviews` :** les demandes de revue de virement (ADR-008) ont leur propre topic, car les consommateurs de `bank.transfers` publient en DLQ les types d'événements qu'ils ne connaissent pas. Même clé et mêmes partitions que `bank.transfers` : l'ordre est garanti par compte émetteur.
- **`bank.transfer-decisions` :** les décisions des conseillers (ADR-008, section 2.2 étape 5), publiées par l'Analytics & Fraud Service. Clé `transferId` : les décisions d'un même virement restent ordonnées ; le Banking Service ignore de toute façon toute décision qui suit la première. Même nombre de partitions que `bank.transfer-reviews`.
- **`bank.transfer-outcomes` :** les refus de virements en attente de revue, publiés par le Banking Service. Le payload reprend celui de `TransferCompleted` avec le code et le motif du refus. Clé `sourceAccountId`, comme `bank.transfers`.
- **`bank.fraud-alerts` :** les alertes créées par les règles de fraude (ADR-008, BF-015) : `HIGH_AMOUNT` pour les virements en attente de revue, `RAPID_SUCCESSION` et `CUMULATIVE_AMOUNT` pour les règles fenêtrées appliquées aux opérations consommées. Clé `customerId` : les alertes d'un même client restent ordonnées, et la déduplication par fenêtre se fait côté service. Le Notification Service en est le consommateur : il prévient le client et l'administrateur.
- **`bank.onboarding-commands`, `bank.onboarding-replies`, `bank.onboarding-failures` :** les trois topics de la saga de bienvenue (ADR-008, section 2.6). Le Customer Service envoie les commandes (`OpenWelcomeAccount`, `GrantWelcomeBonus`, `CancelWelcome`) et reçoit les réponses du Banking Service (`WelcomeAccountOpened`, `WelcomeBonusGranted`, `WelcomeStepFailed`, `WelcomeCancelled`) ; il notifie enfin l'échec à l'Auth Service sur `bank.onboarding-failures`. Clé `customerId` (et `userId` pour les échecs) : les messages d'une même saga restent ordonnés, et chaque topic a son `.DLT` pour les messages inexploitables.
- **Rétention :** 30 jours laissent le temps de rejouer un consommateur. Les alertes de fraude sont gardées 90 jours pour permettre leur analyse.

## Accès

| Depuis | Adresse |
|---|---|
| Un conteneur du réseau Compose | `kafka:29092` |
| Le poste de développement | `localhost:9092` |
| Kafka UI | <http://localhost:8090> |
