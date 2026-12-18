# ADR-014 — Avro et Schema Registry

| | |
|---|---|
| **Statut** | Proposé (étude, non mise en œuvre) |
| **Date** | 2026-12-18 |
| **Lots concernés** | BF-023-15 |

## 1. Contexte

Les événements circulent en **JSON textuel**, avec une enveloppe commune (`contracts/events/envelope.md`) et un JSON Schema par événement (`contracts/events/*.v<N>.json`). Les consommateurs valident à la main (champs requis, `eventType`, `eventVersion`) et ignorent les champs inconnus. Le JSON Schema n'est pas vérifié au moment de la publication : seule la validation du consommateur protège. Les montants sont des textes décimaux, jamais des nombres JSON ([ADR-009](ADR-009-evenements-outbox-consommation.md)).

## 2. Option étudiée

Passer les payloads en **Avro**, avec un **Schema Registry** (Confluent) :

| Élément | Mise en œuvre |
|---|---|
| Schémas | Un `.avsc` par événement dans `contracts/`, générés ou traduits depuis les JSON Schema actuels |
| Registry | Un conteneur supplémentaire (`schema-registry`), URL partagée par les services |
| Producteurs | `KafkaAvroSerializer`, payload binaire, identifiant de schéma dans le message |
| Consommateurs | `KafkaAvroDeserializer`, classes générées ou `GenericRecord` |
| Compatibilité | Le Registry refuse un schéma qui casse les consommateurs (`BACKWARD` par défaut) ; l'évolution d'un contrat se vérifie à la publication du schéma, pas en production |

L'étude porte sur : le conteneur et sa mémoire de plus sur le serveur maison (7,6 Go, voir [ADR-011](ADR-011-kafka-streams-regles-fenetrees.md)) ; la perte du format textuel lisible (Kafka UI, rejeu de DLQ avec `kafka-console-consumer`, clés de message inchangées) ; les montants (Avro a un type `decimal` logique, mais l'enveloppe et les cinq services changent en même temps) ; la compatibilité avec les règles de consommation actuelles (ignorer les champs inconnus, versions v1) ; l'enregistrement du schéma au moment de la publication outbox.

## 3. Alternatives

| Option | Avantages | Coûts |
|---|---|---|
| **JSON textuel + JSON Schema (retenu)** | Lisible partout, contrats versionnés indépendamment, aucune dépendance | Le schéma n'est pas imposé au producteur |
| JSON avec validation au producteur | Le schéma est vérifié des deux côtés, format inchangé | Une dépendance de validation dans chaque service, sans contrainte binaire |
| Avro + Schema Registry (étude) | Contrat imposé au producteur, compatibilité vérifiée au registre, payload compact | Conteneur de plus, format binaire, migration des cinq services et des contrats |
| Protobuf + registry | Mêmes garanties, types plus riches | Comme Avro, plus un langage de schéma à apprendre |

## 4. Décision

Aucune mise en œuvre dans la `1.0.0` : les JSON Schema de `contracts/` sont déjà la source de vérité versionnée, les consommateurs tolèrent les champs inconnus et dédupliquent, et le coût (conteneur, migration simultanée de tous les services, outillage des runbooks) dépasse le bénéfice à cette échelle. L'option est reprise si le nombre de services ou de contrats augmente sensiblement.
