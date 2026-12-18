# BankFlow

Plateforme bancaire **fictive** et **pédagogique** construite en microservices événementiels.

- **Backend** : Java 27, Spring Boot 4.2, Spring Cloud 2026.0, Spring Kafka, PostgreSQL ([ADR-001](docs/adr/ADR-001-stack-backend.md))
- **Frontend** : Angular 22, Angular Material, Signals ([ADR-002](docs/adr/ADR-002-stack-frontend.md))
- **Infrastructure** : Docker Compose, Kafka (KRaft), Kafka UI, Mailpit ; Prometheus et Grafana (profil `monitoring`, [runbook](docs/runbooks/monitoring.md))

## Documentation

| Document | Contenu |
|---|---|
| [Cahier des charges](Cahier_des_charges_technique_BankFlow.docx) | Spécifications techniques de référence (v1.1) |
| [BACKLOG.md](BACKLOG.md) | Lots BF-001 à BF-023 et leurs tâches |
| [docs/adr/](docs/adr/) | Décisions d'architecture (ADR) |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Conventions Git, commits et code |

## Structure du dépôt (cible)

```
bankflow/
├── services/      # un projet Spring Boot indépendant par microservice
│   ├── api-gateway/
│   ├── auth-service/
│   ├── customer-service/
│   ├── banking-service/
│   ├── notification-service/
│   └── analytics-fraud-service/
├── frontend/      # application Angular (bankflow-web)
├── infra/         # Docker, Kafka, PostgreSQL (Prometheus et Grafana)
├── contracts/     # contrats d'événements Kafka versionnés (JSON Schema)
└── docs/          # ADR, architecture, runbooks
```

## Prérequis

- JDK 27 (Eclipse Temurin)
- Node.js LTS supporté par Angular 22
- Docker Desktop (Docker Compose v2)
- Git

## Construire et tester un service

Chaque service se construit seul, avec son wrapper Maven (JDK 27 et Docker requis : les tests utilisent Testcontainers).

```bash
cd services/auth-service
./mvnw verify          # compilation, formatage (Spotless) et tests
./mvnw spotless:apply  # reformate le code
```

La CI GitHub Actions ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) lance `./mvnw verify` sur les six services, puis le lint, les tests et le build du frontend, à chaque push et Pull Request vers `develop` ou `main`.

## Documentation des API (Swagger)

Chaque service applicatif (tous sauf `api-gateway`) a sa classe `OpenApiConfig` (package `infrastructure/openapi`) et embarque `springdoc-openapi-starter-webmvc-ui`. Swagger UI est activé hors du profil `prod-sim` (il est désactivé en production simulée par `application-prod-sim.yaml`).

URLs locales, sur les ports des services (profils `dev` et compose) :

| Service | Swagger UI | Port |
|---|---|---|
| auth-service | <http://localhost:8081/swagger-ui.html> | 8081 |
| customer-service | <http://localhost:8082/swagger-ui.html> | 8082 |
| banking-service | <http://localhost:8083/swagger-ui.html> | 8083 |
| notification-service | <http://localhost:8084/swagger-ui.html> | 8084 |
| analytics-fraud-service | <http://localhost:8085/swagger-ui.html> | 8085 |

Le descriptif JSON est sur `/v3/api-docs` du même port. La Gateway ne route ni Swagger ni `/actuator` : ces URLs ne répondent que si le service est joignable directement. Avec le compose (profil `apps`), les ports des services ne sont pas publiés (seuls 8080 et 8088 le sont) : lancer les services localement (`./mvnw spring-boot:run`) pour les consulter.

## Démarrage

```bash
cp .env.example .env   # puis renseigner les valeurs
docker compose up -d
```

Les ports, les bases et les commandes utiles sont décrits dans [infra/README.md](infra/README.md).

## Avertissement

Projet d'apprentissage : aucune connexion à de vraies banques, aucune donnée réelle.
