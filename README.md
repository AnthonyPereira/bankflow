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

## Démarrage

```bash
cp .env.example .env   # puis renseigner les valeurs
docker compose up -d
```

Les ports, les bases et les commandes utiles sont décrits dans [infra/README.md](infra/README.md).

## Avertissement

Projet d'apprentissage : aucune connexion à de vraies banques, aucune donnée réelle.
