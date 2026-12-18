# ADR-011 — Règles fenêtrées par Kafka Streams

| | |
|---|---|
| **Statut** | Accepté (2026-12-18) |
| **Date** | 2026-12-18 |
| **Lots concernés** | BF-022 (topologie Kafka Streams, tests, documentation), BF-025 (revue de la 0.5.0) |
| **Complète** | ADR-008 (fraude bloquante), ADR-009 (outbox et consommation) |

## 1. Contexte

Les règles RAPID_SUCCESSION (au moins 5 opérations d'un client en 2 minutes) et CUMULATIVE_AMOUNT (retraits et virements émis en EUR au-delà de 10 000 sur 24 h) étaient évaluées par le consommateur `BankingStatisticsConsumer` : chaque opération était écrite dans `customer_operations`, puis les règles relisaient l'historique en base. Cette approche demande une purge nocturne, une requête par événement et une base qui porte les fenêtres. Elle ne calcule pas de fenêtre glissante en temps d'événement : le temps d'ajout en base fait foi.

## 2. Décision

Les deux règles passent dans une topologie Kafka Streams (`analytics-fraud-streams`) de l'Analytics & Fraud Service :

- la topologie lit `bank.transactions` et `bank.transfers`, ne garde que les dépôts, retraits et virements émis (`TRANSFER_OUT`), et redistribue les opérations une seule fois par `customerId` ;
- un processeur (`FraudRulesProcessor`, Processor API) évalue les deux règles sur un magasin clé-valeur unique, en temps d'événement (`occurredAt` de l'enveloppe) ;
- les fenêtres sont glissantes : chaque opération est évaluée avec ses voisines, antérieures et postérieures, quel que soit l'ordre d'arrivée ;
- un rejeu du même événement a la même clé (client, instant, `eventId`) et ne compte qu'une fois ;
- une alerte n'est émise qu'au franchissement du seuil : tant qu'une alerte de la même règle est à moins d'une fenêtre, la règle n'est pas recalculée ;
- un dépassement part vers `FraudDetectionRecorder`, qui écrit l'alerte et `FraudAlertDetected` dans la même transaction (outbox existante) ;
- les seuils restent dans `FraudProperties` (`bankflow.fraud`) ; le drapeau démo se lit toujours dans `customer_contacts` ;
- HIGH_AMOUNT, qui porte sur les virements en revue, reste inchangé.

Les anciennes règles, `CustomerOperationHistory`, `CustomerOperationsPurger` et la table `customer_operations` sont retirées (migration Flyway `V7__suppression_customer_operations.sql`).

### 2.1 Magasin d'opérations

Un seul magasin, persistant (RocksDB, répertoire `FRAUD_STREAMS_STATE_DIR`) et sauvegardé dans son topic changelog ; le profil `test` le met en mémoire. Les clés sont préfixées par le client, donc un parcours ne lit que lui :

| Clé | Contenu |
|---|---|
| `client|o|instant|eventId` | Montant compté dans le cumul (vide pour un dépôt ou une autre devise) |
| `client|h|tranche`, `client|m|…`, `client|s|…` | Sous-total par heure, minute et seconde |
| `client|a|règle|instant` | Alerte déjà émise |

Le coût d'une opération reste borné avec des dizaines de milliers d'opérations en 24 h :

- RAPID_SUCCESSION ne parcourt que l'intervalle d'une fenêtre autour de l'opération et s'arrête au seuil (sous le seuil, cet intervalle compte au plus deux fois le seuil) ;
- CUMULATIVE_AMOUNT additionne les sous-totaux et les seules opérations des secondes de bord ; pour une opération en retard, les fenêtres postérieures sont écartées par intervalles entiers ;
- après une alerte, la règle n'est plus recalculée pendant une fenêtre ;
- aucune valeur stockée ne grossit avec le volume.

La rétention vaut la plus grande fenêtre plus le délai de grâce, comptée depuis l'opération la plus récente. Chaque opération purge son client ; toutes les 10 minutes, un punctuator purge les clients inactifs.

### 2.2 Doublons et pannes

- L'identifiant d'alerte est déterministe (client, règle, tranche de la durée de la fenêtre), et `FraudDetectionRecorder` ne crée ni alerte ni événement s'il existe déjà, pour ce client et cette règle, une alerte à moins d'une fenêtre de la détection. Cela couvre les rejeux, le passage de minuit et la bascule depuis la 0.4.0, dont les alertes ont des UUID aléatoires.
- La marque d'alerte n'est posée dans le magasin qu'après l'écriture en base (jamais pour une détection écartée par le filtre d'âge), et un message rejoué est réévalué : un échec ne perd pas d'alerte.
- Base indisponible : l'écriture est retentée avec une attente qui double (1 s à 30 s, 91 s au total), sous le `max.poll.interval.ms` de Kafka Streams. Ensuite le thread échoue.
- Panne du thread Streams : le gestionnaire d'exception non gérée renvoie `REPLACE_THREAD` (le thread est remplacé, l'application continue), et chaque remplacement est compté par `bankflow.streams.thread.replacements`. Un `StateListener` journalise les transitions et alimente la jauge `bankflow.streams.state` (1 si RUNNING ou REBALANCING, 0 sinon). L'indicateur `streams` renvoie UNKNOWN, jamais DOWN, hors du groupe readiness, comme l'indicateur Kafka.
- À l'arrêt, l'instance quitte son groupe (`leaveGroupOnClose`) : le redémarrage n'attend pas l'expiration de l'ancien membre (45 s).
- Les messages illisibles incrémentent `bankflow.streams.invalid.records{reason}`, une fois par message.

## 3. Alternatives écartées

| Approche | Avantages | Coûts |
|---|---|---|
| **Consommateur classique et historique en base (retenu avant)** | Simple, une seule base, transactionnel avec les statistiques. | Une écriture et une requête par opération, purge nocturne, fenêtres calculées à chaque événement par SQL. |
| **Kafka Streams, processeur et magasin d'opérations (retenu)** | Temps d'événement, état local restaurable depuis le changelog, aucune requête par événement, coût borné par opération. | Un état local à gérer, une dépendance supplémentaire, les fenêtres à écrire soi-même. |
| **Kafka Streams, `SlidingWindows` avec agrégat par fenêtre (essayé)** | Fenêtres natives, peu de code. | L'agrégat garde tous les `eventId` de la fenêtre et il est recopié à chaque opération : coût quadratique sur 24 h. Les opérations au-delà du délai de grâce sont écartées. |
| **Flink ou un moteur externe** | Très puissant pour les fenêtres. | Un service lourd de plus, hors de proportion pour deux règles, incompatible avec la mémoire du serveur. |

## 4. Mémoire du serveur

Le serveur maison dispose de 7,6 Go de RAM, partagés entre les services Spring Boot, Kafka et PostgreSQL (voir [ADR-001](ADR-001-stack-backend.md) et le BACKLOG). RocksDB est borné par `BoundedRocksDbConfig` : cache de blocs partagé de 16 Mo (index, filtres et tampons d'écriture inclus), tampons d'écriture de 4 Mo plafonnés à 8 Mo au total par un `WriteBufferManager`, fichiers ouverts limités. L'Analytics & Fraud Service passe à 768 Mo en production : à faire dans le compose de `deploy-platform`. Le coût réel reste à mesurer en production.

## 5. Réglages

- **Délai de grâce** (`bankflow.fraud.streams.grace`, 10 minutes) : durée gardée au-delà de la plus grande fenêtre. Une opération en retard n'est jamais écartée ; au-delà de ce délai, ses voisines les plus anciennes peuvent avoir été purgées.
- **Filtre d'âge** (`bankflow.fraud.streams.max-detection-age`, 24 h par défaut, 3650 jours en test) : un nouveau groupe Streams relit les 30 jours de topics. Avant `FraudDetectionRecorder`, toute détection dont `detectedAt` est plus ancien que `maintenant - max-detection-age` est ignorée, sans alerte ni événement ; elle est comptée par `bankflow.fraud.detections.skipped{reason="too_old"}` et journalisée en INFO de façon agrégée.

## 6. Conséquences

**Positives**
- Plus de table `customer_operations`, plus de purge nocturne, plus de requête par événement.
- Les fenêtres suivent le temps de l'événement : un rejeu d'historique ne crée pas de fausses alertes, et un rattrapage en désordre est évalué.
- Les détections se testent sans Kafka réel (`TopologyTestDriver`).

**Négatives et risques**
- L'état local n'a pas à survivre à la perte du conteneur : il est reconstruit depuis le topic changelog (démarrage plus long, pas de volume obligatoire).
- Une activité suspecte continue donne au plus une alerte par règle et par fenêtre.
- Une détection écartée par le filtre d'âge ne marque pas la règle : pendant un rejeu d'historique, la règle est recalculée à chaque opération au-delà du seuil et `bankflow.fraud.detections.skipped` compte chacune de ces détections.
- Au premier démarrage, Kafka Streams relit les topics depuis le début (`earliest`) : les détections plus anciennes que `max-detection-age` sont ignorées. Les statistiques antérieures à la rétention ne sont pas reconstituées.
- Les messages illisibles sont ignorés avec un journal sans valeur, et non envoyés en Dead Letter Topic comme dans le consommateur classique.

## 7. Statistiques du jour en temps réel (BF-022-04)

Une deuxième topologie, séparée du calcul de fraude, tourne dans le même service avec son propre
`application.id` (`analytics-stats-streams`) et son propre dossier d'état : une deuxième application
Streams sur le même cluster, pas un changement de celle des règles fenêtrées.

- Lecture de `bank.transactions` et `bank.transfers`, mêmes enveloppes ; seuls les types
  `DepositCompleted`, `WithdrawalCompleted` et `TransferCompleted` comptent (un virement une seule
  fois, comme `/analytics/global`).
- **Aucune donnée client** n'est lue ni conservée : la clé d'agrégation est `jour UTC|devise`.
- Déduplication par `eventId` dans un magasin dédié (`statistics-seen-events`, rétention de 7 jours
  purgée par ponctuation), sur le modèle de la topologie de fraude.
- Agrégation en KTable matérialisée dans `statistics-live-store` : nombre d'opérations et volume par
  devise, montants additionnés en `BigDecimal` et sérialisés en texte, jamais en double.
- Exposition : `GET /analytics/global/live`, réservée à `ROLE_ADMIN` comme `/analytics/global`.
  Lecture par requête interactive ; si l'application Streams n'est pas encore prête, réponse 503
  (ProblemDetail, code `STATS_NOT_READY`). Les agrégats couvrant toute la banque sans donnée client,
  un administrateur restreint à la démonstration reçoit une réponse vide, conformément à la règle de
  `/analytics/global` (les données hors démonstration ne sortent jamais pour son jeton).
- Mémoire : RocksDB borné par le même `BoundedRocksDbConfig` (section 4).
