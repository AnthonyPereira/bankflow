# ADR-011 — Règles fenêtrées par Kafka Streams

| | |
|---|---|
| **Statut** | Accepté (2026-12-18) |
| **Date** | 2026-12-18 |
| **Lots concernés** | BF-022 (topologie Kafka Streams, tests, documentation) |
| **Complète** | ADR-008 (fraude bloquante), ADR-009 (outbox et consommation) |

## 1. Contexte

Les règles RAPID_SUCCESSION (au moins 5 opérations d'un client en 2 minutes) et CUMULATIVE_AMOUNT (retraits et virements émis en EUR au-delà de 10 000 sur 24 h) étaient évaluées par le consommateur `BankingStatisticsConsumer` : chaque opération était écrite dans `customer_operations`, puis les règles relisaient l'historique en base. Cette approche demande une purge nocturne, une requête par événement et une base qui porte les fenêtres. Elle ne calcule pas de fenêtre glissante en temps d'événement : le temps d'ajout en base fait foi.

## 2. Décision

Les deux règles passent dans une topologie Kafka Streams (`analytics-fraud-streams`) de l'Analytics & Fraud Service :

- la topologie lit `bank.transactions` et `bank.transfers`, ne garde que les dépôts, retraits et virements émis (`TRANSFER_OUT`), et re-clé les opérations par `customerId` ;
- les fenêtres sont glissantes (`SlidingWindows`) en temps d'événement (`occurredAt` de l'enveloppe), avec une tolérance de retard de 30 secondes ;
- les opérations d'une fenêtre sont indexées par `eventId` : un rejeu du même événement ne compte qu'une fois ;
- un dépassement part vers `FraudDetectionRecorder`, qui écrit l'alerte et `FraudAlertDetected` dans la même transaction (outbox existante) ;
- l'identifiant d'alerte est déterministe (client, règle, tranche alignée sur la durée de la fenêtre) : un rejeu insère `ON CONFLICT DO NOTHING` et ne produit ni alerte ni événement en double ;
- les seuils restent dans `FraudProperties` (`bankflow.fraud`) ; le drapeau démo se lit toujours dans `customer_contacts` ;
- HIGH_AMOUNT, qui porte sur les virements en revue, reste inchangé.

Les anciennes règles, `CustomerOperationHistory`, `CustomerOperationsPurger` et la table `customer_operations` sont retirées (migration Flyway `V7__suppression_customer_operations.sql`).

Le state store est persistant (RocksDB, répertoire `FRAUD_STREAMS_STATE_DIR`) ; le profil `test` le met en mémoire. Les tests unitaires utilisent `TopologyTestDriver`.

## 3. Alternatives écartées

| Approche | Avantages | Coûts |
|---|---|---|
| **Consommateur classique et historique en base (retenu avant)** | Simple, une seule base, transactionnel avec les statistiques. | Une écriture et une requête par opération, purge nocturne, fenêtres calculées à chaque événement par SQL, plus lent à grossir. |
| **Kafka Streams (retenu)** | Fenêtres glissantes natives en temps d'événement, état local et restaurable depuis le topic de changelog, aucune requête par événement, rejeux déterministes. | Un état local à gérer (disque, sauvegarde), une dépendance supplémentaire, une configuration à maîtriser (application.id, commit interval, grace). |
| **Flink ou un moteur externe** | Très puissant pour les fenêtres. | Un service lourd de plus, hors de proportion pour deux règles, incompatible avec la mémoire du serveur. |

## 4. Mémoire du serveur

Le serveur maison dispose de 7,6 Go de RAM, déjà partagés entre les services Spring Boot, Kafka et PostgreSQL (voir [ADR-001](ADR-001-stack-backend.md) et le BACKLOG). Kafka Streams ajoute un thread par topologie et un état local dont la taille dépend du volume dans les fenêtres : 24 h de retraits et virements par client, avec un tampon de tolérance. L'état est persistant et borné par la rétention des fenêtres (fenêtre + délai de grâce de 10 minutes). Le coût mémoire réel reste à mesurer en production ; il s'ajoute à la limite de 512 Mo de l'Analytics & Fraud Service dans le compose de production, qui doit être revue avant la mise en ligne de la `0.4.0` (BF-023-20).

## 4 bis. Décisions de la revue de la 0.5.0

- **Délai de grâce de 10 minutes** (`bankflow.fraud.streams.grace`, 30 s auparavant) : un événement en retard à cause d'une panne de Kafka ou de la base (2 minutes par exemple) ne doit pas être ignoré. Le profil `test` garde 30 jours.
- **Filtre d'âge** (`bankflow.fraud.streams.max-detection-age`, 1 h par défaut, 3650 jours en test) : un nouveau groupe Streams relit les 30 jours de topics. Avant `FraudDetectionRecorder`, toute détection dont `detectedAt` est plus ancien que `maintenant - max-detection-age` est ignorée, sans alerte ni événement ; elle est comptée par `bankflow.fraud.detections.skipped{reason="too_old"}` et journalisée en INFO de façon agrégée.
- **Limite acceptée** : l'alerte est dédupliquée par tranche fixe de la fenêtre ; une rafale qui chevauche deux tranches peut produire deux alertes.
- **Panne du thread Streams** : le gestionnaire d'exception non gérée renvoie `REPLACE_THREAD` (le thread est remplacé, l'application continue). Un `StateListener` journalise les transitions et alimente la jauge `bankflow.streams.state` (1 si RUNNING ou REBALANCING, 0 sinon). L'indicateur `streams` renvoie UNKNOWN, jamais DOWN, hors du groupe readiness, comme l'indicateur Kafka. Les messages illisibles incrémentent `bankflow.streams.invalid.records{reason}`.
- **Mémoire** : RocksDB est borné par `BoundedRocksDbConfig` (cache de blocs partagé de 16 Mo, index et filtres inclus, 2 write buffers de 4 Mo, fichiers ouverts limités). L'Analytics & Fraud Service passe à 768 Mo en production : à faire dans le compose de `deploy-platform`.
- **État local non persistant** : la restauration repose sur les topics changelog ; un nouveau conteneur reconstruit son état depuis eux (démarrage plus long, pas de volume obligatoire).

## 5. Conséquences

**Positives**
- Plus de table `customer_operations`, plus de purge nocturne, plus de requête par événement.
- Les fenêtres suivent le temps de l'événement : un rejeu d'historique ne crée pas de fausses alertes.
- Les détections se testent sans Kafka réel (`TopologyTestDriver`).

**Négatives et risques**
- L'état local n'a pas à survivre aux redémarrages : il est reconstruit depuis les topics changelog (voir 4 bis).
- Une panne de l'écriture en base arrête l'application Streams (comportement par défaut) : elle redémarre et rejoue, sans doublon grâce à l'identifiant déterministe.
- Au premier démarrage avec `auto.offset.reset` par défaut (`latest`), les opérations antérieures ne sont pas rejouées : les alertes ne portent que sur les opérations postérieures au déploiement. Les statistiques antérieures ne sont pas reconstituées non plus.
- La déduplication des alertes est alignée sur des tranches fixes (2 minutes, 24 heures) : une rafale qui chevauche deux tranches peut donner deux alertes.
- Les messages illisibles sont ignorés avec un journal sans valeur, et non envoyés en Dead Letter Topic comme dans le consommateur classique.
