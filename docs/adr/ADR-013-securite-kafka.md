# ADR-013 — Sécurité Kafka (TLS, SASL, ACL, comptes techniques)

| | |
|---|---|
| **Statut** | Proposé (étude, non mise en œuvre) |
| **Date** | 2026-12-18 |
| **Lots concernés** | BF-023-14 |

## 1. Contexte

Les listeners du broker sont en `PLAINTEXT` (`KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: INTERNAL:PLAINTEXT,EXTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT`) : aucun chiffrement, aucune authentification, aucune autorisation. Tout processus qui atteint le port 29092 du réseau Docker (ou 9092 en local, publié sur `127.0.0.1` seulement) peut lire et écrire tous les topics. Le risque reste contenu : en local, les ports ne sont publiés que sur `127.0.0.1`. Les messages ne portent ni nom ni IBAN, mais ceux de `bank.users` et `bank.customers` contiennent l'adresse email (données fictives ou de démonstration).

## 2. Option étudiée

| Brique | Mise en œuvre côté broker | Effet côté services |
|---|---|---|
| **TLS** | `SSL` sur les listeners, certificats (CA interne, keystore/truststore montés dans les conteneurs) | `spring.kafka.*.ssl` (truststore) dans chaque `application.yaml` |
| **SASL** | `SASL_SSL` en interne, mécanisme `SCRAM-SHA-512`, comptes stockés côté broker (`kafka-configs.sh --add-scram`) | `username`/`password` par service, secret dans le `.env` ou le compose |
| **ACL** | `authorizer.class.name=StandardAuthorizer` (KRaft), un compte technique par service, `--add` des droits par topic : `write` sur ses topics producteurs, `read` et `describe` sur ceux qu'il consomme, `write` sur leurs DLT, `read` sur ses consumer groups, droits sur les topics internes de Kafka Streams | Rien en code, seulement les droits |
| Comptes techniques | Un par service (par exemple `auth-service`, `banking-service`), créés par le conteneur `kafka-init` | Un secret par service |

L'étude porte sur : la gestion des certificats (génération, renouvellement, montage dans les images) ; le conteneur `kafka-init`, qui crée les comptes SCRAM avant le démarrage des services ; les healthchecks (le `kafka-broker-api-versions.sh` du healthcheck devrait lui aussi s'authentifier) ; Kafka UI et les commandes des runbooks (rejeu de DLQ, reset d'offsets), qui devront s'authentifier ; le coût de reprise de tous les `application.yaml` et du compose de `deploy-platform`.

## 3. Alternatives

| Option | Avantages | Coûts |
|---|---|---|
| **PLAINTEXT partout (retenu pour l'instant)** | Aucun réglage, runbooks simples | Quiconque accède au réseau Docker lit et écrit tout |
| SASL en clair (`SASL_PLAINTEXT`) | Authentification sans gérer de certificats | Aucun chiffrement ; mots de passe en clair sur le réseau interne |
| SASL_SSL + ACL complet (étude) | Chiffrement, authentification, moindre privilège | Certificats et secrets à exploiter, runbooks et healthchecks à adapter |

## 4. Décision

Aucune mise en œuvre dans la `1.0.0` : la surface d'attaque est réduite (en local aucun port publié au-delà de `127.0.0.1`, réseau Docker interne, données fictives) et le coût porte sur toute la chaîne d'exploitation. Si Kafka devient joignable depuis l'extérieur du poste ou du serveur, SASL_SSL et les ACL deviennent un prérequis.
