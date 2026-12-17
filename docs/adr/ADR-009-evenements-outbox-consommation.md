# ADR-009 — Événements bancaires, Outbox et consommation fiable

| | |
|---|---|
| **Statut** | Accepté (2026-12-08) |
| **Date** | 2026-12-08 |
| **Lots concernés** | BF-010 (événements métier), BF-011 (Outbox), BF-012 (Notification Service), BF-013 (idempotence et DLQ), BF-018-01 (écran des notifications) |
| **Complète** | ADR-004 (référence client), ADR-006 (comptabilité et cohérence) |

## 1. Contexte

Jusqu'à la `0.2.x`, seuls l'Auth Service et le Customer Service publient des événements, **directement** après la validation de la transaction (`@TransactionalEventListener(AFTER_COMMIT)`). C'est une double écriture : si Kafka est indisponible au mauvais moment, la base est à jour mais l'événement est perdu. Pour `UserRegistered`, un rejeu au démarrage compense cette perte.

La `0.3.0` fait publier au Banking Service ses faits métier (comptes, dépôts, retraits, virements), et le Notification Service les consomme. Une notification perdue ou envoyée deux fois se voit tout de suite : il faut une publication sans perte et une consommation sans doublon.

## 2. Décision

### 2.1 Événements bancaires

| Événement | Topic | Clé | Moment |
|---|---|---|---|
| `AccountCreated` | `bank.accounts` | `accountId` | ouverture d'un compte |
| `AccountClosed` | `bank.accounts` | `accountId` | clôture d'un compte |
| `DepositCompleted` | `bank.transactions` | `accountId` | dépôt exécuté |
| `WithdrawalCompleted` | `bank.transactions` | `accountId` | retrait exécuté |
| `TransferCompleted` | `bank.transfers` | `sourceAccountId` | virement exécuté |

- Les contrats sont dans `contracts/events/*.v1.json`. `TransactionCompleted`, prévu au cahier des charges, est abandonné : il doublait les trois événements d'opération.
- Les payloads sont minimaux : identifiants, montant, devise, rôle de l'auteur (`CLIENT` ou `ADMIN`). Ni IBAN, ni nom, ni libellé saisi par le client. `TransferCompleted` porte les deux `customerId`, pour notifier l'émetteur et le bénéficiaire.
- **Montants en texte décimal** à deux décimales (`"150.00"`), jamais en nombre JSON, pour ne jamais passer par un flottant.
- Les compensations (`COMPENSATION`, ADR-006) ne sont pas publiées en `0.3.0`.

### 2.2 Transactional Outbox dans le Banking Service

- Le service métier écrit l'événement dans la table `outbox_events` **dans la même transaction** que l'opération. Si la transaction est annulée, l'événement l'est aussi.
- Un publisher planifié (toutes les secondes) lit un lot de 100 événements `PENDING` dont l'heure de tentative est passée, avec `SELECT … FOR UPDATE SKIP LOCKED`. Il les envoie à Kafka en attendant l'accusé de réception, puis les marque `PUBLISHED`.
- En cas d'échec, `attempts` augmente et la tentative suivante est repoussée de `min(2^attempts, 300)` secondes. Un échec transitoire est retenté sans fin : l'événement reste `PENDING`, et à partir de 10 tentatives chaque nouvelle tentative est journalisée en erreur. Le statut `FAILED` est réservé aux erreurs permanentes : payload illisible, `RecordTooLargeException` ou `SerializationException` au moment de l'envoi. Le rejeu manuel est décrit dans un runbook.
- Les événements `PUBLISHED` de plus de 7 jours sont purgés chaque nuit.
- La publication directe (BF-010-05) n'est pas réalisée dans le Banking Service : le problème qu'elle illustre se voit déjà dans les publishers directs des deux autres services. Ceux-ci passent à l'outbox en fin de `0.3.0` (BF-011-07).

### 2.3 `eventId` stable et déduplication

- L'`eventId` d'un événement publié par une outbox est l'identifiant de sa ligne d'outbox. Une republication (crash entre l'envoi et le marquage, *at-least-once*) garde donc le même `eventId`.
- Chaque consommateur a une table `processed_events` (`event_id`, `consumer_name`, `processed_at`, unique sur les deux premiers). Il l'insère dans la même transaction que l'effet métier. Un doublon viole la contrainte : il est acquitté sans effet.
- Les événements publiés directement (`UserRegistered`, `CustomerCreated`, `CustomerUpdated`) peuvent être republiés avec un nouvel `eventId`. Leurs consommateurs restent aussi idempotents sur la clé métier (ADR-004).

### 2.4 Erreurs et Dead Letter Topics

- Un Dead Letter Topic `<topic>.DLT` par topic, avec autant de partitions que l'original, créé par `infra/kafka/create-topics.sh`.
- **Erreurs permanentes**, envoyées directement en DLT : message illisible (`ErrorHandlingDeserializer`), enveloppe ou payload invalide, `eventType` ou `eventVersion` inconnus.
- **Erreurs temporaires** (base, SMTP, réseau) : retentées 10 fois avec un backoff exponentiel plafonné à 60 s (environ 5 minutes, de quoi couvrir un redémarrage de la base) par `DefaultErrorHandler`, puis envoyées en DLT. Révisé en 0.3.0 : 4 tentatives sur 15 s envoyaient des événements valides en DLT au moindre redémarrage.
- L'offset n'est validé qu'après l'effet métier (`AckMode.RECORD`). Un message en DLT ne bloque jamais la partition.
- Les en-têtes de diagnostic de Spring Kafka (topic, partition, offset d'origine, exception) accompagnent le message. Les journaux ne reprennent jamais le contenu du message.

### 2.5 Notification Service

- **Adresse email** (BF-012-06) : copie locale `customer_contacts` (`customerId`, `email`, `demo`, `occurredAt`) alimentée par `bank.customers`, qui contient déjà l'email. Les événements plus anciens que l'état connu sont ignorés, comme dans le Banking Service. Il n'y a pas d'appel REST au Customer Service.
- La notification est enregistrée `PENDING` dans la même transaction que `processed_events`, puis envoyée. Un job planifié retente les envois en échec (statuts `SENT` et `FAILED`).
- **En ligne, les emails partent vers un Mailpit interne, jamais exposé** : aucun vrai email n'est envoyé.
- **Temps réel** : `GET /notifications/stream` en Server-Sent Events, routé par la Gateway. Le JWT étant gardé en mémoire et `EventSource` ne pouvant pas envoyer d'en-tête `Authorization`, le front lit le flux avec `fetch` en streaming. Le flux ne porte que les notifications du client courant. Un battement toutes les 25 secondes garde la connexion ouverte derrière Traefik et Cloudflare.

## 3. Alternatives écartées

| Alternative | Raison du rejet |
|---|---|
| Publication directe dans le Banking Service, puis remplacement par l'outbox | Du code écrit pour être jeté ; le problème est déjà démontrable avec les publishers existants. |
| Transactions Kafka (*exactly-once*) entre base et broker | Ne couvre pas la base PostgreSQL : la double écriture reste. |
| CDC (Debezium) sur la table d'outbox | Un composant de plus (Kafka Connect), trop lourd pour le serveur de 8 Go. |
| Déduplication sur la seule clé métier | Un dépôt et un autre dépôt du même montant sur le même compte sont deux faits distincts : seule l'identité de l'événement les distingue. |
| Appel REST au Customer Service pour obtenir l'email | Couple l'envoi d'une notification à la disponibilité d'un autre service. |
| WebSocket pour les notifications | Bidirectionnel inutile ici, plus lourd à sécuriser derrière la Gateway et Traefik. |
| `EventSource` avec le jeton dans l'URL | Le jeton finirait dans les journaux d'accès. |

## 4. Conséquences

**Positives**
- Aucun événement bancaire perdu en cas de panne de Kafka : ils attendent dans l'outbox.
- Aucun effet métier en double chez les consommateurs, et aucune partition bloquée par un message invalide.

**Négatives et risques**
- Délai d'environ une seconde entre l'opération et la publication.
- La table d'outbox et les tables `processed_events` grossissent : purges planifiées nécessaires.
- Les messages en DLT demandent une intervention humaine (runbook).
- Une connexion SSE ouverte par onglet : le Notification Service tient ces connexions en mémoire, avec une seule instance.
