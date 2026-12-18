# Flux d'événements Kafka

État au 2026-12-18, version `0.5.0` en ligne. Tous les producteurs (Auth, Customer, Banking et Analytics & Fraud Service) publient leurs topics par une Transactional Outbox (section ci-dessous). Le format des messages est décrit dans [contracts/events](../../contracts/events/envelope.md).

## Vue d'ensemble

```mermaid
flowchart LR
    subgraph AUTH["Auth Service"]
        direction TB
        REG["RegistrationService<br/>inscription"]
        PUBU["UserRegisteredPublisher<br/>après le commit"]
        REPLAY["UserRegisteredReplayer<br/>au démarrage : republie<br/>tous les utilisateurs"]
        REG -- "événement Spring<br/>UserRegistered" --> PUBU
        REPLAY -- "send()" --> PUBU
    end

    TU[("bank.users<br/>clé : userId")]

    subgraph CUST["Customer Service"]
        direction TB
        CONSU["UserRegisteredConsumer<br/>group customer-service<br/>valide, ignore les admins"]
        CREG["CustomerRegistrationService<br/>idempotent sur userId"]
        CADM["CustomerAdminService<br/>suspension, réactivation"]
        PUBC["CustomerEventPublisher<br/>après le commit"]
        CONSU --> CREG
        CREG -- "CustomerCreated<br/>(+ CustomerUpdated)" --> PUBC
        CADM -- "CustomerUpdated" --> PUBC
    end

    TC[("bank.customers<br/>clé : customerId")]

    subgraph BANK["Banking Service"]
        direction TB
        CONSC["CustomerEventsConsumer<br/>group banking-service"]
        SYNC["CustomerRefSynchronizer<br/>ignore les événements périmés"]
        REFS[("customer_refs")]
        SEED["DemoAccountsSeeder<br/>comptes de demo.client"]
        CONSC --> SYNC
        SYNC --> REFS
        SYNC -- "événement Spring<br/>CustomerRefCreated" --> SEED
    end

    PUBU --> TU --> CONSU
    PUBC --> TC --> CONSC

    subgraph AF["Analytics & Fraud Service"]
        direction TB
        CONSB["BankingStatisticsConsumer<br/>group analytics-fraud-service"]
        STATS[("daily_statistics")]
        RULES["Topologie Kafka Streams<br/>analytics-fraud-streams<br/>RAPID_SUCCESSION, CUMULATIVE_AMOUNT"]
        REC["FraudDetectionRecorder<br/>alerte + outbox, même transaction"]
        CONSB --> STATS
        RULES --> REC
    end

    PUBB[("bank.transactions · bank.transfers<br/>clés : accountId")]
    PUBB --> CONSB
    PUBB --> RULES
    REC -- "FraudAlertDetected" --> TFA[("bank.fraud-alerts<br/>clé : customerId")]

    UNUSED[("bank.accounts<br/>créé, pas encore utilisé")]
```

## Détection de fraude fenêtrée (BF-015)

En plus de la revue des virements au-dessus du seuil (ci-dessus), l'Analytics &amp; Fraud Service applique des règles fenêtrées aux opérations de `bank.transactions` et `bank.transfers`. Depuis BF-022 ([ADR-011](../adr/ADR-011-kafka-streams-regles-fenetrees.md)), une topologie Kafka Streams (`application.id` `analytics-fraud-streams`) les évalue en temps d'événement (`occurredAt`) ; l'historique `customer_operations` n'existe plus.

```mermaid
flowchart LR
    K1[("bank.transactions<br/>bank.transfers")] --> T["Topologie Kafka Streams<br/>fenêtres glissantes par client<br/>déduplication par eventId"]
    K1 --> C["BankingStatisticsConsumer<br/>daily_statistics"]
    T --> R["FraudDetectionRecorder<br/>alerte + outbox, même transaction"]
    R --> A[("fraud_alerts<br/>une alerte par client,<br/>règle et tranche")]
    R --> O["OutboxPublisher"]
    O --> K2[("bank.fraud-alerts")]
```

- Les opérations comptées sont les dépôts, retraits et virements émis (`TRANSFER_OUT`) ; `OperationCompensated` n'est pas compté. Un message illisible est ignoré avec un journal sans valeur.
- L'identifiant d'alerte est déterministe : un rejeu n'insère rien de plus (`ON CONFLICT DO NOTHING`).
- Le state store est persistant (`FRAUD_STREAMS_STATE_DIR`), en mémoire dans le profil `test`.

- **RAPID_SUCCESSION** (sévérité MEDIUM) : au moins 5 opérations du même client dans les 2 minutes.
- **CUMULATIVE_AMOUNT** (sévérité HIGH) : somme des retraits et virements émis en EUR du même client supérieure à 10 000 sur 24 h.
- Les seuils sont réglés dans `application.yaml` sous `bankflow.fraud`. Une alerte de même règle pour le même client dans la fenêtre de la règle n'est pas recréée, et le virement n'est jamais annulé : les règles observent, elles ne bloquent pas.
- Chaque alerte publie `FraudAlertDetected` v1 sur `bank.fraud-alerts` par l'outbox, avec `customerId` comme clé de message (contrat [FraudAlertDetected.v1.json](../../contracts/events/FraudAlertDetected.v1.json)).

## Annulation d'une opération (0.4.0)

Quand un conseiller annule un dépôt ou un retrait (écriture inverse), le Banking Service publie `OperationCompensated` v1 sur `bank.transactions` par l'outbox, dans la même transaction que l'écriture de compensation (contrat [OperationCompensated.v1.json](../../contracts/events/OperationCompensated.v1.json)). La clé de message est l'`accountId`, la même que `DepositCompleted` ou `WithdrawalCompleted` : l'ordre par compte est conservé. Le payload porte `originalOccurredAt`, le moment de l'opération annulée, car la déduction porte sur son jour et non sur celui de la compensation.

- **Analytics & Fraud Service** : déduit le montant et une opération de `daily_statistics`, sur le jour de `originalOccurredAt` (même conversion Europe/Paris que l'existant), idempotent sur `eventId`, sans jamais passer sous zéro. La déduction n'alimente pas les règles de fraude fenêtrées, qui ne comptent que les opérations.
- **Notification Service** : ignore le type sans créer de notification et sans le renvoyer en DLT.

## Saga de virement contrôlé (ADR-008)

Un virement au-dessus du seuil de revue traverse un aller-retour entre le Banking Service et l'Analytics & Fraud Service :

```mermaid
sequenceDiagram
    autonumber
    participant B as Banking Service
    participant K1 as bank.transfer-reviews
    participant F as Analytics & Fraud Service
    participant K2 as bank.transfer-decisions
    participant K3 as bank.transfer-outcomes
    participant K4 as bank.transfers

    B->>B: virement PENDING_REVIEW, fonds réservés (outbox)
    B->>K1: TransferReviewRequested (demo : client de démonstration ?)
    F->>F: alerte HIGH_AMOUNT + revue OPEN
    F->>K2: TransferReviewDecided (APPROVED ou REJECTED, motif)
    K2->>B: TransferDecisionConsumer (idempotent sur eventId)
    participant N as Notification Service
    alt APPROVED et contrôles d'exécution passés
        B->>B: réservation levée, débit, crédit, deux Transaction + LedgerEntry, COMPLETED
        B->>K4: TransferCompleted (outbox, reviewed = true)
        K4->>N: « Virement de … validé et envoyé » au client source
    else REJECTED, destination clôturée ou client suspendu
        B->>B: réservation levée, statut REJECTED avec reasonCode
        B->>K3: TransferRejected (outbox)
        K3->>N: « Virement de … refusé : motif » au client source
    end
    K1->>N: TransferReviewRequested → « Virement de … en attente de validation » au client source
```

- Le Banking Service traite chaque décision dans une transaction qui porte aussi la marque `processed_events` : une double livraison n'a qu'un effet.
- La première décision traitée pour un virement gagne : une décision contradictoire suivante est acquittée sans effet.
- Le refus est décidé avant toute modification de solde ; un virement inconnu part en `bank.transfer-decisions.DLT`.
- L'Analytics &amp; Fraud Service consomme aussi `bank.transfer-outcomes` (contrat TransferRejected v1) : une revue encore APPROVED ou OPEN passe REJECTED avec le motif de l'événement, ou à défaut un libellé français selon le `reasonCode`, et l'alerte `HIGH_AMOUNT` du virement passe de OPEN à REVIEWED. Un rejeu du même `eventId` ne change rien ; une revue inconnue ou déjà REJECTED est acquittée sans effet ; tout autre type d'événement publié sur ce topic est ignoré sans DLT, seul un message inexploitable y part.

## Saga de bienvenue (ADR-008, section 2.6)

L'ouverture d'un compte pour un nouveau client est orchestrée par le Customer Service :

```mermaid
sequenceDiagram
    autonumber
    participant C as Customer Service
    participant K1 as bank.onboarding-commands
    participant B as Banking Service
    participant K2 as bank.onboarding-replies

    C->>K1: OpenWelcomeAccount (sagaId, customerId)
    K1->>B: OnboardingCommandsConsumer (idempotent sur eventId)
    B->>B: ouvre le compte courant EUR (AccountCreated publié)
    B->>K2: WelcomeAccountOpened (outbox, même transaction)
    C->>K1: GrantWelcomeBonus
    B->>B: dépôt du bonus (DepositCompleted publié)
    B->>K2: WelcomeBonusGranted (outbox)
    opt échec ou annulation
        B->>K2: WelcomeStepFailed ou WelcomeCancelled (outbox)
        C->>K1: CancelWelcome
        B->>B: écriture inverse du bonus, clôture du compte à zéro
        B->>K2: WelcomeCancelled (outbox)
    end
```

- Les commandes et les réponses d'une même saga partagent la clé `customerId` : elles restent ordonnées.
- Si la référence du client n'est pas encore arrivée sur `bank.customers`, l'ouverture est rejetée comme erreur passagère (10 tentatives, puis DLT) : la commande est rejouée sans réponse d'échec.
- Un client de démonstration ou un client ayant atteint sa limite de comptes reçoit `WelcomeStepFailed` : le Customer Service arrête alors la saga et notifie l'échec à l'Auth Service sur `bank.onboarding-failures`.
- Un client devenu inéligible en cours de parcours (client suspendu par un admin, compte clôturé avant le bonus) reçoit `WelcomeSkipped` du Banking Service, qui ne crédite rien : la saga passe en `COMPLETED`, sans compensation, sans suspension du client ni notification d'échec.
- Si le compte a une activité postérieure au bonus (fonds retenus, dépôt ou dépense), le Banking Service répond `WelcomeCancellationRefused` sans rien débiter ni clôturer : le Customer Service passe la saga en `MANUAL_REVIEW` (revue manuelle), sans suspendre le client ni notifier d'échec.
- Une commande reçue après l'annulation de la saga est acquittée sans effet.
- Une annulation alors qu'aucun compte n'avait été ouvert laisse une ligne `welcome_accounts` annulée sans compte : un `OpenWelcomeAccount` ou un `GrantWelcomeBonus` tardif de cette saga ne fait rien.

## Banking Service : outbox

Le Banking Service publie ses faits métier (comptes, dépôts, retraits, virements) par une Transactional Outbox ([ADR-009](../adr/ADR-009-evenements-outbox-consommation.md)). Le service métier écrit l'événement dans `outbox_events` dans la même transaction que l'opération : si elle est annulée, l'événement l'est aussi. `OutboxPublisher` lit chaque seconde un lot d'événements `PENDING` (`FOR UPDATE SKIP LOCKED`), les envoie en attendant l'accusé de Kafka, puis les marque `PUBLISHED`. En cas d'échec, la tentative suivante est repoussée de `min(2^n, 300)` secondes, sans limite (`ERROR` dans les logs à partir de 10 tentatives). Le statut `FAILED` est réservé aux erreurs permanentes (contenu illisible, message trop volumineux, sérialisation impossible). Le lot s'arrête au premier échec, car Kafka est alors probablement indisponible. Tant qu'un événement attend sa reprise ou reste `FAILED`, les suivants de la même clé ne partent pas, même d'un lot à l'autre : l'ordre par compte est garanti, avec une seule instance du service. Un événement `FAILED` se reprend à la main ([runbook](../runbooks/rejeu-dlq.md#événement-doutbox-en-échec-définitif)). `eventId` est l'identifiant de la ligne d'outbox, stable en cas de republication. Les événements publiés depuis plus de 7 jours sont purgés chaque nuit.

```mermaid
flowchart LR
    SVC["AccountService<br/>OperationService<br/>TransferService"] -- "même transaction" --> OB[("outbox_events")]
    OB --> PUB["OutboxPublisher<br/>toutes les secondes"]
    PUB --> TA[("bank.accounts")]
    PUB --> TT[("bank.transactions")]
    PUB --> TR[("bank.transfers")]
```

Le diagramme suivant suit un dépôt, puis les deux pannes que l'outbox absorbe : Kafka indisponible, et un arrêt du service entre l'envoi et le marquage. Dans les deux cas, l'événement est republié avec le même `eventId`, et les consommateurs l'ignorent s'ils l'ont déjà traité (`processed_events`).

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant S as OperationService
    participant DB as PostgreSQL (banking_db)
    participant P as OutboxPublisher
    participant K as Kafka
    participant N as Notification Service

    C->>S: POST /accounts/{id}/deposits
    S->>DB: BEGIN : mise à jour du solde + INSERT outbox_events (PENDING)
    S->>DB: COMMIT
    S-->>C: 201 Created
    Note over S,DB: Si l'opération échoue, le ROLLBACK annule aussi l'événement

    loop Toutes les secondes
        P->>DB: SELECT ... WHERE status = 'PENDING' FOR UPDATE SKIP LOCKED
        P->>K: send(bank.transactions, clé = accountId, eventId = id de la ligne)
        alt Kafka indisponible
            K--xP: erreur ou délai dépassé
            P->>DB: attempts + 1, next_attempt_at = maintenant + min(2^n, 300) s
            Note over P,DB: Reste PENDING ; les événements de même clé attendent
        else Accusé reçu
            K-->>P: ack (acks=all)
            P->>DB: status = 'PUBLISHED', published_at
            P->>DB: COMMIT
        end
    end

    Note over P,DB: Arrêt du service après l'ack mais avant le COMMIT : la ligne reste PENDING
    P->>K: nouvel envoi, même eventId
    K->>N: le message arrive deux fois
    N->>N: eventId déjà présent dans processed_events : ignoré
```

## Inscription d'un client, pas à pas

```mermaid
sequenceDiagram
    autonumber
    participant A as Auth Service
    participant K1 as bank.users
    participant C as Customer Service
    participant K2 as bank.customers
    participant B as Banking Service

    A->>A: enregistre l'utilisateur (transaction SQL)
    A->>K1: UserRegistered, après le commit
    K1->>C: UserRegisteredConsumer
    C->>C: crée le client s'il n'existe pas
    C->>K2: CustomerCreated, après le commit
    C-->>K1: offset validé après le traitement
    K2->>B: CustomerEventsConsumer
    B->>B: crée ou met à jour customer_refs
    B-->>K2: offset validé après le traitement
    Note over B: Le Banking Service retrouve désormais<br/>le client sans appeler le Customer Service
```

## Règles qui rendent le flux sûr

| Règle | Classe ou réglage |
|---|---|
| Rien n'est publié si la transaction SQL échoue | L'événement est écrit dans l'outbox, dans la transaction métier (`AuthEvents`, `CustomerEvents`, `BankingEvents`), puis publié par l'`OutboxPublisher` |
| Le broker ne crée pas de doublon lors d'un renvoi | `acks: all` et `enable.idempotence: true` |
| Un doublon ou un rejeu ne change rien | `CustomerRegistrationService` (idempotent sur `userId`), `CustomerRefSynchronizer` (idempotent sur `customerId`) |
| Les messages d'un même client restent dans l'ordre | La clé Kafka fixe la partition, et `occurredAt` écarte les événements périmés côté Banking |
| Un message n'est validé qu'une fois traité | `enable-auto-commit: false` |
| Un message invalide ne bloque jamais la partition | Les consumers lèvent `InvalidEventException` : il part en Dead Letter Topic (`<topic>.DLT`) |
| Les logs ne contiennent jamais de données personnelles | Seuls le topic, la partition, l'offset et le type d'exception sont journalisés |

## Gestion des erreurs des consumers

| Service | Erreur passagère | Erreur de format |
|---|---|---|
| Customer Service | 10 nouvelles tentatives (de 1 s à 60 s, environ 5 min), puis `bank.users.DLT` | Envoi immédiat en `bank.users.DLT` |
| Banking Service | 10 nouvelles tentatives (de 1 s à 60 s, environ 5 min), puis `bank.customers.DLT` | Envoi immédiat en `bank.customers.DLT` |
| Notification Service | 10 nouvelles tentatives (de 1 s à 60 s, environ 5 min), puis `bank.transactions.DLT`, `bank.transfers.DLT`, `bank.transfer-reviews.DLT`, `bank.transfer-outcomes.DLT` ou `bank.customers.DLT` | Envoi immédiat dans la DLT du topic d'origine |
| Analytics &amp; Fraud Service | 10 nouvelles tentatives (de 1 s à 60 s, environ 5 min), puis `bank.transactions.DLT`, `bank.transfers.DLT`, `bank.transfer-reviews.DLT` ou `bank.transfer-outcomes.DLT` | Envoi immédiat dans la DLT du topic d'origine |

Les trois consumers sont idempotents sur `eventId` (table `processed_events`). Pour rejouer une DLT, voir le [runbook de rejeu](../runbooks/rejeu-dlq.md).

## Limites connues

- **Kafka en panne au moment de l'envoi.** L'événement reste dans l'outbox et l'`OutboxPublisher` le retente. `UserRegisteredReplayer` remet tous les utilisateurs dans l'outbox au démarrage de l'Auth Service, pour amorcer les projections quand les topics ont expiré.
- **Analytics & Fraud Service** : consomme `bank.transactions`, `bank.transfers` (statistiques et règles de fraude fenêtrées), `bank.transfer-reviews` (revues des virements bloqués) et `bank.transfer-outcomes` (refus de virements notifiés par le Banking Service).
