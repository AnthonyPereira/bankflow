# ADR-012 — Kafka multi-broker et répliqué

| | |
|---|---|
| **Statut** | Proposé (étude, non mise en œuvre) |
| **Date** | 2026-12-18 |
| **Lots concernés** | BF-023-13 |

## 1. Contexte

L'environnement tourne sur **un seul broker** en mode KRaft (`docker-compose.yml` ; la production, décrite dans `deploy-platform`, a aussi un seul broker) : `replication-factor 1` sur tous les topics, `min.insync.replicas=1`, facteurs de réplication interne (`offsets.topic.replication.factor`, `transaction.state.log.replication.factor`) à 1. Le volume `kafka-data` porte les données. Une perte du volume Kafka supprime les événements non encore consommés et la fenêtre de rejeu. Les données métier restent dans PostgreSQL (un `docker compose down -v`, lui, supprime aussi le volume PostgreSQL).

## 2. Option étudiée

Passer à **trois brokers** KRaft :

| Réglage | Actuel | Cible |
|---|---|---|
| `KAFKA_PROCESS_ROLES` | `broker,controller` sur un nœud | un nœud combiné par instance, ou brokers et contrôleurs séparés |
| `KAFKA_CONTROLLER_QUORUM_VOTERS` | `1@kafka:9093` | trois votants |
| `replication-factor` des topics | 1 | 2 ou 3 |
| `min.insync.replicas` | 1 | 2 avec un facteur 3 |
| Facteurs des topics internes | 1 | 3 |

L'étude porte sur : la mémoire (en local, le broker a 512 Mo de tas au plus et une limite de 1 Go, à multiplier) et le CPU du serveur maison (7,6 Go de RAM partagés avec les services Spring, PostgreSQL, Prometheus et Grafana) ; la construction des images et du `create-topics.sh` (facteur en paramètre) ; la migration d'un cluster à un nœud vers trois (les partitions à facteur 1 ne peuvent pas être étendues sans re-réplication manuelle) ; l'ordre de démarrage du quorum.

## 3. Alternatives

| Option | Avantages | Coûts |
|---|---|---|
| **Un seul broker (retenu pour l'instant)** | Mémoire minimale, simple, cohérent avec le profil pédagogique | Perte des topics si le volume disparaît ; indisponibilité pendant les redémarrages |
| Trois brokers sur la même machine | Survit à la perte d'un répertoire de log, pas à la panne de la machine | Mémoire triplée, complexité d'exploitation pour une panne qui reste possible |
| Trois brokers répartis (hors périmètre) | Réelle tolérance de panne | Nécessite plusieurs machines, hors du serveur maison |
| Sauvegardes PostgreSQL seules (voir section 4) | Simple, déjà scripté | Ne couvre que la donnée, pas la disponibilité |

## 4. Décision

Aucune mise en œuvre dans la `1.0.0` : le coût mémoire n'est pas compatible avec le serveur maison et la perte du volume Kafka ne touche pas les données métier des producteurs. Le risque accepté : un événement déjà `PUBLISHED` mais pas encore consommé n'est pas renvoyé par l'outbox, et les notifications, statistiques ou projections correspondantes manquent. Les sauvegardes PostgreSQL ([runbook](../runbooks/sauvegardes.md)) restent la seule mesure de persistance. L'option est reprise si le projet quitte la machine unique.
