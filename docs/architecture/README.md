# Architecture

Vue d'ensemble de la plateforme, alimentée au lot **BF-023** d'après `docker-compose.yml`, `infra/kafka/create-topics.sh` et les `@KafkaListener` des six services. Le détail des flux est dans [flux-evenements.md](../kafka/flux-evenements.md) et [virement.md](virement.md).

- [Flux d'événements Kafka](../kafka/flux-evenements.md) : producteurs, consumers, topics, sagas, détection de fraude.
- [Déroulé d'un virement](virement.md) : contrôles, idempotence, verrous, saga de revue.

## Vue contexte (C4 niveau 1)

Un utilisateur unique (client ou administrateur) accède à la plateforme bancaire fictive par le front Angular. Les notifications partent par email (Mailpit en local). Le système s'appuie sur PostgreSQL, Kafka et, en local seulement, des outils d'observation.

```mermaid
C4Context
    title BankFlow — contexte
    Person(user, "Utilisateur", "Client ou administrateur de la banque fictive")
    System(bankflow, "BankFlow", "Banque fictive pédagogique : comptes, opérations, virements, notifications, fraude")
    System_Ext(mail, "Mailpit", "SMTP et interface web (en production : Mailpit interne)")
    SystemDb_Ext(pg, "PostgreSQL", "Une base par service")
    System_Ext(kafka, "Kafka (KRaft)", "Un broker, topics d'événements")
    Rel(user, bankflow, "HTTPS / navigateur")
    Rel(bankflow, mail, "Envoie les emails")
    Rel(bankflow, pg, "Persiste les données")
    Rel(bankflow, kafka, "Publie et consomme les événements")
```

## Vue conteneurs (C4 niveau 2)

D'après `docker-compose.yml` (projet `bankflow`) : six services Spring Boot derrière la Gateway, un front Angular, PostgreSQL, Kafka (un broker KRaft), Kafka UI, Mailpit, et le monitoring (Prometheus et Grafana, profil `monitoring`).

```mermaid
C4Container
    title BankFlow — conteneurs (profil Docker `apps`)

    Person(user, "Utilisateur")

    Container_Boundary(front, "Navigateur / conteneur frontend") {
        Container(web, "bankflow-web", "Angular 22", "Application et /api sur la même origine (port 8088)")
    }

    System_Boundary(services, "Services Spring Boot (profil apps)") {
        Container(gw, "api-gateway", "Spring Cloud Gateway :8080", "JWT, CORS, rate limit, correlationId, routes /api/**")
        Container(auth, "auth-service :8081", "Java 27, Spring Boot", "Inscription, sessions, refresh tokens, admin racine")
        Container(cust, "customer-service :8082", "Java 27, Spring Boot", "Fiches clients, orchestrateur de la saga de bienvenue")
        Container(bank, "banking-service :8083", "Java 27, Spring Boot", "Comptes, opérations, virements, ledger, bénéficiaires, relevés")
        Container(notif, "notification-service :8084", "Java 27, Spring Boot", "Notifications email, contacts clients")
        Container(anal, "analytics-fraud-service :8085", "Java 27, Spring Boot", "Statistiques, revues de virements, règles de fraude (Kafka Streams)")
    }

    ContainerDb(pg, "PostgreSQL", "bankflow/postgres:local :5432", "Une base et un utilisateur par service")
    Container(kafka, "Kafka", "apache/kafka:4.4.0 :9092 (interne :29092)", "Topics bank.* créés par kafka-init, DLT")
    ContainerDb(kd, "kafka-data", "Volume", "Données du broker")
    Container(kui, "Kafka UI :8090", "kafbat/kafka-ui", "Inspection des topics et groups")
    Container(mp, "Mailpit :8025", "axllent/mailpit", "SMTP :1025 et interface")
    Container(prom, "Prometheus :9090", "Profil monitoring", "Scrape /actuator/prometheus, rétention 3 jours")
    Container(graf, "Grafana :3000", "Profil monitoring", "Dashboards, lecture seule publique")

    Rel(user, web, "Utilise")
    Rel(web, gw, "HTTP /api")
    Rel(gw, auth, "Route /api/auth/**")
    Rel(gw, cust, "Route /api/customers/**")
    Rel(gw, bank, "Route /api/accounts, /api/transfers, /api/transactions, /api/beneficiaries, /api/admin")
    Rel(gw, notif, "Route /api/notifications/**")
    Rel(gw, anal, "Route /api/analytics/**")
    Rel(gw, auth, "Vérifie le JWT via JWKS")
    Rel(auth, pg, "auth_db")
    Rel(cust, pg, "customer_db")
    Rel(bank, pg, "banking_db")
    Rel(notif, pg, "notification_db")
    Rel(anal, pg, "analytics_db")
    Rel(auth, kafka, "outbox bank.users")
    Rel(auth, kafka, "Consomme bank.onboarding-failures")
    Rel(cust, kafka, "outbox bank.customers, onboarding-commands, onboarding-failures")
    Rel(bank, kafka, "outbox bank.accounts, transactions, transfers, transfer-reviews, transfer-outcomes, onboarding-replies")
    Rel(anal, kafka, "outbox bank.fraud-alerts, bank.transfer-decisions")
    Rel(notif, kafka, "Consomme les topics d'événements")
    Rel(cust, kafka, "Consomme bank.users, onboarding-replies")
    Rel(bank, kafka, "Consomme bank.customers, onboarding-commands, transfer-decisions")
    Rel(anal, kafka, "Consomme bank.customers, transactions, transfers, transfer-reviews, transfer-outcomes")
    Rel(prom, gw, "Scrape l'API Gateway et chaque service")
    Rel(graf, prom, "Interroge")
    Rel(notif, mp, "Envoie les emails")
    Rel(user, graf, "Consulte les dashboards")
    Rel(user, kui, "Inspecte Kafka")
    Rel(user, mp, "Lit les emails")
```

La Gateway ne route pas `/actuator` : Prometheus scrape chaque service directement sur le réseau Docker interne (voir le [runbook monitoring](../runbooks/monitoring.md)).

## Flux d'événements

Les topics sont créés par [`infra/kafka/create-topics.sh`](../../infra/kafka/create-topics.sh) (12 topics + 12 DLT, rétention 30 jours, 90 pour les alertes de fraude). Producteurs et consommateurs vérifiés dans les `@KafkaListener` et les outbox :

```mermaid
flowchart LR
    subgraph PROD["Producteurs (outbox)"]
        A["auth-service<br/>bank.users"]
        C["customer-service<br/>bank.customers · bank.onboarding-commands<br/>bank.onboarding-failures"]
        B["banking-service<br/>bank.accounts · bank.transactions · bank.transfers<br/>bank.transfer-reviews · bank.transfer-outcomes<br/>bank.onboarding-replies"]
        F["analytics-fraud-service<br/>bank.fraud-alerts · bank.transfer-decisions"]
    end

    subgraph CONS["Consommateurs"]
        C1["customer-service<br/>bank.users · bank.onboarding-replies"]
        B1["banking-service<br/>bank.customers · bank.onboarding-commands · bank.transfer-decisions"]
        N1["notification-service<br/>bank.transactions · bank.transfers<br/>bank.transfer-reviews · bank.transfer-outcomes<br/>bank.customers · bank.fraud-alerts"]
        F1["analytics-fraud-service<br/>bank.customers · bank.transactions · bank.transfers<br/>bank.transfer-reviews · bank.transfer-outcomes"]
        A1["auth-service<br/>bank.onboarding-failures"]
    end

    A --> C1
    C --> B1
    C --> N1
    C --> F1
    B --> C1
    C --> A1
    B --> N1
    B --> F1
    F --> B1
    F --> N1
```

Détails et contrats : [flux-evenements.md](../kafka/flux-evenements.md), [topics.md](../kafka/topics.md), [contracts/README.md](../../contracts/README.md).

## Diagrammes de séquence

### Outbox (publication sans perte)

Commun aux quatre services producteurs ; exemple avec un dépôt du Banking Service ([ADR-009](../adr/ADR-009-evenements-outbox-consommation.md)).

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
            Note over P,DB: Les événements de même clé attendent le sien
        else Accusé reçu
            K-->>P: ack (acks=all)
            P->>DB: status = 'PUBLISHED', published_at
        end
    end

    Note over P,DB: Arrêt du service après l'ack mais avant le COMMIT : la ligne reste PENDING
    P->>K: nouvel envoi, même eventId
    K->>N: le message arrive deux fois
    N->>N: eventId déjà présent dans processed_events : ignoré
```

Un événement dont l'envoi échoue durablement reste `PENDING` et est retenté sans fin ; le statut `FAILED` est réservé aux erreurs permanentes. Voir les runbooks [outbox bloquée](../runbooks/outbox-bloquee.md) et [rejeu de DLQ](../runbooks/rejeu-dlq.md).

### Saga d'initialisation client (orchestration, [ADR-010](../adr/ADR-010-saga-initialisation-client.md))

Orchestrée par le Customer Service, état dans `onboarding_sagas`.

```mermaid
sequenceDiagram
    autonumber
    participant A as Auth Service
    participant C as Customer Service
    participant K0 as bank.users
    participant K1 as bank.onboarding-commands
    participant B as Banking Service
    participant K2 as bank.onboarding-replies
    participant K3 as bank.onboarding-failures

    A->>K0: UserRegistered (outbox)
    K0->>C: UserRegisteredConsumer
    C->>C: crée la fiche client + saga ACCOUNT_REQUESTED (même transaction)
    C->>K1: OpenWelcomeAccount (outbox)
    K1->>B: OnboardingCommandsConsumer (idempotent sur eventId)
    B->>B: ouvre le compte courant EUR
    B->>K2: WelcomeAccountOpened (outbox)
    K2->>C: OnboardingReplyConsumer
    C->>C: BONUS_REQUESTED, GrantWelcomeBonus (outbox)
    C->>K1: GrantWelcomeBonus
    K1->>B: commande
    B->>B: dépôt du bonus
    B->>K2: WelcomeBonusGranted (outbox)
    K2->>C: réponse
    C->>C: COMPLETED

    opt une étape échoue (à la place de la suite ci-dessus)
        B->>K2: WelcomeStepFailed
        K2->>C: réponse
        C->>C: COMPENSATING, CancelWelcome (outbox)
        C->>K1: CancelWelcome
        K1->>B: commande
        B->>B: écriture inverse du bonus, clôture du compte à zéro
        B->>K2: WelcomeCancelled (outbox)
        K2->>C: réponse
        C->>C: COMPENSATED, client SUSPENDED
        C->>K3: OnboardingFailed (outbox)
        K3->>A: désactive l'utilisateur et révoque ses refresh tokens
    end
```

Cas particuliers : `WelcomeSkipped` (client devenu inéligible : `COMPLETED` sans compensation), `WelcomeCancellationRefused` (compte avec activité : `MANUAL_REVIEW`). Le détail complet est dans [flux-evenements.md](../kafka/flux-evenements.md#saga-de-bienvenue-adr-008-section-26).

### Saga de virement contrôlé (chorégraphie, [ADR-008](../adr/ADR-008-fraude-bloquante-sagas.md))

Un virement au-dessus du seuil de revue (5 000,00 par défaut, `bankflow.transfers.review-threshold`) :

```mermaid
sequenceDiagram
    autonumber
    participant U as Utilisateur
    participant B as Banking Service
    participant K1 as bank.transfer-reviews
    participant F as Analytics & Fraud Service
    participant K2 as bank.transfer-decisions
    participant K3 as bank.transfer-outcomes
    participant N as Notification Service

    U->>B: POST /transfers (montant > seuil)
    B->>B: contrôles habituels, fonds réservés (hold), statut PENDING_REVIEW
    B-->>U: 202 Accepted
    B->>K1: TransferReviewRequested (outbox, même transaction)
    K1->>F: TransferReviewRequested
    F->>F: alerte HIGH_AMOUNT + revue OPEN
    K1->>N: « Virement de … en attente de validation »
    U->>F: l'administrateur décide (POST /api/analytics/fraud-reviews/{id}/decision)
    F->>K2: TransferReviewDecided (APPROVED ou REJECTED, motif)
    K2->>B: TransferDecisionConsumer (idempotent sur eventId)
    alt APPROVED et contrôles d'exécution passés
        B->>B: réservation levée, débit, crédit, deux transactions + écritures, COMPLETED
        B->>N: TransferCompleted (outbox) → « Virement … validé et envoyé »
    else REJECTED, destination clôturée ou client suspendu
        B->>B: réservation levée, statut REJECTED avec reasonCode
        B->>K3: TransferRejected (outbox)
        K3->>N: « Virement … refusé : motif »
        K3->>F: la revue passe REJECTED, l'alerte HIGH_AMOUNT passe REVIEWED
    end
```

La première décision traitée pour un virement gagne ; une décision contradictoire est acquittée sans effet. Le détail est dans [flux-evenements.md](../kafka/flux-evenements.md#saga-de-virement-contrôlé-adr-008).
