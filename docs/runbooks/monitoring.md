# Monitoring local — Prometheus et Grafana

Prometheus et Grafana tournent en local dans le profil Docker `monitoring`. Ils
n'ont aucun effet sur le `docker compose up` habituel : ils ne démarrent qu'à
la demande. Aucun code Java n'est partagé : ce ne sont que des images officielles
et des fichiers de configuration.

## Lancer

```bash
docker compose --profile monitoring up -d
```

Arrêter :

```bash
docker compose --profile monitoring down
```

Accès (publiés uniquement sur 127.0.0.1) :

| Outil | URL | Rôle |
|---|---|---|
| Grafana | http://127.0.0.1:3000 | Dashboards |
| Prometheus | http://127.0.0.1:9090 | Interface de requête directe |

Prometheus scrape chaque service Spring Boot sur le réseau Docker interne
(`/actuator/prometheus`), toutes les 15 s, avec une rétention de 3 jours
(rétention courte : donnée de monitoring locale, rien à conserver).

## Dashboards

Quatre dashboards provisionnés dans le dossier `BankFlow`, en lecture seule
(aucune modification possible depuis l'interface) :

| Dashboard | Contenu |
|---|---|
| Santé des services | `up`, mémoire JVM (`jvm_memory_used_bytes`), latence et erreurs HTTP (`http_server_requests_seconds_*`) |
| Activité Kafka | lag de consommation par groupe et par topic (`kafka_consumer_fetch_manager_records_lag`) |
| Transactions | virements par issue (`bankflow_transfers_total{outcome}`), alertes de fraude par règle (`bankflow_fraud_alerts_total{rule}`) |
| Erreurs et DLQ | messages en DLT (`bankflow_dlt_messages_total{topic}`), outbox en attente et en échec (`bankflow_outbox_pending`, `bankflow_outbox_failed`), notifications en échec (`bankflow_notifications_failed_total`) |

Uniquement des métriques techniques agrégées : aucune donnée par client.

## Politique de sécurité

- **Lecture seule publique** : la connexion anonyme est activée avec le rôle
  `Viewer`, le formulaire de connexion est désactivé et l'édition est
  interdite. Explore et l'alerting sont désactivés.
- Le contenu exposé se limite aux métriques techniques agrégées listées
  ci-dessus : **rien de sensible**. Si une métrique métier nominative venait à
  être ajoutée, elle ne doit pas être exposée sur ce Grafana public.
- Le mot de passe admin sert uniquement pour les tâches d'administration ; il
  vient du `.env` (`GRAFANA_ADMIN_PASSWORD`, valeur d'exemple dans
  `.env.example`, défaut dans le compose). Le compte admin n'est jamais
  distribué.
- Aucun port n'est publié au-delà de `127.0.0.1`.

## Fichiers

- `infra/monitoring/prometheus.yml` : configuration de scrape.
- `infra/monitoring/grafana/provisioning/` : datasource Prometheus et
  déclaration des dashboards.
- `infra/monitoring/grafana/dashboards/` : les 4 dashboards JSON.
- `docker-compose.yml` : services `prometheus` et `grafana` (profil
  `monitoring`, images épinglées, `mem_limit` 256m chacun).
