# CLAUDE.md — BankFlow

Repères pour reprendre le projet d'une session à l'autre. La source de vérité reste le [BACKLOG](BACKLOG.md) (statut de chaque tâche) et les [conventions](CONTRIBUTING.md). Ce fichier résume l'essentiel et **l'état d'avancement**, à mettre à jour à chaque étape importante.

## Projet

Banque fictive pédagogique en microservices : 6 services Spring Boot indépendants, un front Angular, Kafka et PostgreSQL. Aucune donnée réelle. Le dépôt GitHub `AnthonyPereira/bankflow` est **public** et doit le rester.

| Élément | Version / choix |
|---|---|
| Backend | Java 27, Spring Boot 4.2.0, Spring Cloud 2026.0.0 (Gateway), Maven wrapper par service ([ADR-001](docs/adr/ADR-001-stack-backend.md)) |
| Frontend | Angular 22, Angular Material, Vitest ([ADR-002](docs/adr/ADR-002-stack-frontend.md)) |
| Session | JWT court en mémoire et refresh token en cookie HttpOnly, avec rotation ([ADR-003](docs/adr/ADR-003-sessions-refresh-token.md)) |
| Qualité | Spotless (google-java-format AOSP), ESLint et Prettier, SonarQube/SonarCloud, CI GitHub Actions |

## Arborescence

- `services/<service>/` : un projet Maven autonome par service. **Aucune classe partagée** entre services.
- `frontend/bankflow-web/` : Angular (`core/` dont `core/auth` avec les modèles d'auth, `features/`, `testing/`).
- `infra/` : Dockerfile Spring commun, config Kafka et PostgreSQL. `docker-compose.yml` est à la racine.
- `docs/` : ADR, architecture, runbooks (`deploiement.md`, `sonarqube.md`).
- `contracts/` : contrats d'événements Kafka.

**Packages Java** : quatre couches (`api`, `application`, `domain`, `infrastructure`). Dans chaque couche, un sous-package par fonctionnalité (`application/login`, `domain/user`, `infrastructure/security/jwt`). Dans une fonctionnalité, seuls les contrôleurs, services, entités et dépôts restent à la racine : les records et exceptions vont dans `dto/`, `validation/`, `model/`, `config/`, `event/` ou `exception/`, et les `ApiExceptionHandler` dans `api/error/`. La Gateway se range en `filter/`, `error/` et `security/`. Le détail est dans [services/README.md](services/README.md).

## Commandes

```bash
# Backend : depuis services/<service>/ (JDK 27 requis, Docker lancé pour Testcontainers)
./mvnw spotless:apply verify

# Frontend : depuis frontend/bankflow-web/
npx prettier --write src && npm run lint && npx ng test --watch=false && npm run build

# Tout lancer en local (le .env est créé depuis .env.example et n'est jamais commité)
docker compose --profile apps up -d --build
docker compose --profile apps down
```

En local : application sur http://localhost:8088, Gateway sur http://localhost:8080/api, Kafka UI sur http://localhost:8090, Mailpit sur http://localhost:8025.

Profils Spring : `dev` (défaut), `prod-sim` (serveur maison) et `test` (tests automatisés).

## Façon de travailler

- **Gitflow** : une branche `feature/BF-XXX-description` par sujet, une PR vers `develop`, fusion en merge commit (`gh pr merge --merge`) **dès que la CI est verte**, sans attendre de validation. Seules les branches `release/*` et `hotfix/*` vont vers `main`.
- **Commits** : Conventional Commits en français, par exemple `feat(auth): …`, `refactor: …` ou `build: …`.
- **Actions externes** (passer le dépôt en privé, toucher au serveur maison, créer une release) : seulement à la demande explicite de l'utilisateur.
- **Après chaque tâche** : cocher le BACKLOG et mettre à jour la doc concernée (ADR, README).

## Pièges connus

- **Fins de ligne** : tout le dépôt est en LF (`.gitattributes`), sauf les `*.cmd`, `*.bat` et `*.ps1`, qui sont en CRLF. Un script Python sous Windows écrit en CRLF par défaut : il faut passer `newline="\n"`, sinon Spotless échoue. Il ne faut jamais convertir les `mvnw.cmd`.
- **Ports Windows** : le 5432, et parfois le 5433, sont pris sur le poste. En local, PostgreSQL est publié sur `POSTGRES_HOST_PORT=55432`.
- **Docker** doit être démarré avant `mvn verify`, sinon les tests Testcontainers échouent avec « Could not find a valid Docker environment ».
- Dans une boucle shell, `mvn … | tail` renvoie le code de retour de `tail`, pas celui de Maven. Il faut tester le code de retour de Maven lui-même.
- **CI** : un échec « artifact absent » sur Maven Central se règle en relançant le job (`gh run rerun <id> --failed`).

## Mise en ligne

- **Cible** : `https://bankflow.anthonypereira.dpdns.org`, sur le serveur maison (Traefik et tunnel Cloudflare).
- **Déclenchement** : une fusion dans `main` lance la CI et `.github/workflows/deploy.yml`, qui attend une CI verte puis publie les images sur GHCR. Le dépôt **privé** `AnthonyPereira/deploy-platform` interroge l'API toutes les 5 minutes depuis son runner auto-hébergé `serveur-maison-deploy-platform`, et met en ligne la dernière version publiée. bankflow ne détient aucun jeton vers deploy-platform.
- **Runner** : il ne doit **jamais** être enregistré sur `bankflow`, car le dépôt est public.
- **Procédure** : [docs/runbooks/deploiement.md](docs/runbooks/deploiement.md).

## État d'avancement (2026-12-18)

**`0.3.0` en ligne** sur `https://bankflow.anthonypereira.dpdns.org` (tag `v0.3.0`, #142) : événements, outbox et notifications. Le Notification Service et un Mailpit interne ont été ajoutés au compose de `deploy-platform` le 2026-12-17, avec Kafka à 768 Mo. Déploiement réussi ; la cloche n'a pas été testée en ligne par Claude.

**`0.4.0` en ligne** depuis le 2026-12-17 (#160 à #174) : virements suspects avec validation admin, alertes de fraude, bonus de bienvenue, statistiques, tableau de bord admin, bénéficiaires, relevés CSV/PDF. `analytics-fraud-service` est dans le compose de `deploy-platform`. Les fonctionnalités n'ont pas été testées en ligne par Claude. Le tag `v0.4.0` n'a pas été posé.
- Les statistiques antérieures à la rétention Kafka (30 jours) ne sont pas reconstituées.
- Poste local : lancer les agents un par un et laisser les tests Java à la CI quand la mémoire est basse.

**`0.5.0` en ligne** depuis le 2026-12-18 (#183, report #184, tag `v0.5.0`) : Prometheus et Grafana en local, logs JSON avec `correlationId`, tests de résilience, règles de fraude en Kafka Streams ([ADR-011](docs/adr/ADR-011-kafka-streams-regles-fenetrees.md)). Seuls les accès HTTP ont été vérifiés en ligne par Claude, pas les fonctionnalités.
- Mise en ligne difficile : réseau du serveur instable (DNS et TLS vers Docker Hub et GHCR), puis `auth-service` `unhealthy` : il démarre en 176 s, au-delà des ~120 s tolérées par le contrôle de santé (délai de grâce porté à 240 s sur `develop`, **pas encore en ligne**). Le site a été indisponible environ 10 minutes ; le relancement du workflow l'a rétabli.
- Grafana en production (BF-023-21) : limiter le débit au proxy, mettre Grafana à jour, mesurer la mémoire du serveur (RocksDB, Prometheus, Grafana) ; modification de `deploy-platform` sur accord explicite.
- Retour arrière vers la `0.4.0` : voir le runbook de déploiement.
- `deploy-platform` définit `JAVA_TOOL_OPTIONS: -Xmx256m …`, qui **remplace** les options d'allègement de l'image (GC série, `-Xss512k`, plafonds code cache et metaspace). À corriger après la mise en ligne du nouveau délai, sur accord explicite.
- Serveur après la `0.5.0` (2026-12-18) : 2,7 Go disponibles sur 7,6 Go, 1,2 Go de swap.
- Restent ouverts : BF-020-03 (montants et refus à la création), `socketTimeout` JDBC absent des services autres que Banking.

### Prochaines étapes

1. Feuille de route jusqu'à la `1.0.0` décidée le 2026-12-08 : jalons et décisions dans le [BACKLOG](BACKLOG.md) (`0.3.0` événements et notifications, `0.4.0` fraude, sagas et statistiques, `0.5.0` observabilité et flux, `1.0.0` finalisation), fraude bloquante et sagas dans l'[ADR-008](docs/adr/ADR-008-fraude-bloquante-sagas.md), ajouts hors cahier des charges dans BF-024. Mémoire du serveur mesurée le 2026-12-08 (3,3 Go disponibles sur 7,6 Go) : JVM allégées dans `infra/docker/spring-boot.Dockerfile`, Kafka à passer à 768 Mo dans deploy-platform avec la `0.3.0` (accord explicite de l'utilisateur requis).
2. La CI ne se lance pas sur les PR vers `release/*` : il faut la lancer à la main (`gh workflow run ci.yml --ref <branche>`) avant de fusionner.
3. Le run planifié de `deploy-platform` peut échouer sur une panne réseau du runner (téléchargement de `actions/checkout`) : relancer `Déploiement` à la main.
