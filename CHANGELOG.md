# Changelog

Toutes les évolutions notables de BankFlow. Le format suit [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/) et les versions suivent [SemVer](https://semver.org/lang/fr/).

## [Non publié]

## [1.0.0] — 2026-12-18

### Ajouté

- **Visite guidée** (BF-024-04) : page « Comment ça marche » avec déclenchement d'une notification et d'une alerte de fraude.
- **Alertes de fraude notifiées** (BF-012, BF-015) : cloche et email pour le client et l'administrateur ; `demo.admin` ne voit que les clients de démonstration.
- **Statistiques en temps réel** (BF-022-04) : `GET /analytics/global/live`, agrégé avec une KTable Kafka Streams.
- **Alertes Prometheus** (BF-020-10) et métriques des montants et des refus de virement (BF-020-03).
- **Sauvegardes PostgreSQL** : scripts et [runbook](docs/runbooks/sauvegardes.md).
- **Documentation** (BF-023) : schémas d'architecture, runbooks outbox et offsets, ADR-012 à 014.
- Tests des statistiques, des bornes de fraude et parcours E2E d'inscription et d'historique.

### Corrigé

- Aucun événement `FraudAlertDetected` n'était publié pour les virements de montant élevé.
- Un jeton dont le `sub` n'est pas un UUID renvoie 401 et non 500.
- Contrôle de santé des services Java : délai de grâce porté de 60 à 240 s. Sur le serveur maison, un démarrage de 176 s faisait déclarer `auth-service` en panne.

### Déploiement

- `analytics-fraud-service` exécute une seconde application Kafka Streams : mémoire à mesurer après mise en ligne.
- Trois nouvelles images pour le serveur : `prometheus`, `grafana` (12.4.17) et `backup` (sauvegarde nocturne des bases).
- Nouvelle variable `NOTIFICATIONS_ADMIN_EMAIL` pour le Notification Service.

## [0.5.0] — 2026-12-18

### Ajouté

- **Monitoring** (BF-020) : métriques Prometheus techniques et métier, quatre dashboards Grafana (santé, Kafka, transactions, erreurs), profil Docker `monitoring` en local.
- **Logs structurés** (BF-020) : JSON avec `correlationId`, propagé en HTTP et dans les en-têtes Kafka.
- **Tests de résilience** (BF-019) : pannes de Kafka, PostgreSQL et SMTP, rejeux, concurrence ; [rapport](docs/resilience.md).

### Modifié

- **Règles de fraude sur fenêtre** (BF-022, [ADR-011](docs/adr/ADR-011-kafka-streams-regles-fenetrees.md)) : réécrites avec Kafka Streams.

### Corrigé

- **Fraude** : les opérations accumulées pendant un arrêt de moins de 24 h donnent bien des alertes.
- **Monitoring** : panneau de latence alimenté, `/actuator/health/kafka` consultable, `GRAFANA_ADMIN_PASSWORD` exigé seulement pour le profil `monitoring`.

### Déploiement

- L'image `analytics-fraud-service` utilise désormais un état local Kafka Streams ; sa consommation mémoire est à mesurer après mise en ligne.
- Prometheus et Grafana ne sont pas encore au compose de production (BF-023-21).
- Le retour à la `0.4.0` demande de recréer d'abord la table `customer_operations`, supprimée par la migration `V7` de l'Analytics Service : voir la section « Retour arrière de la 0.5.0 » du [runbook de déploiement](docs/runbooks/deploiement.md).

## [0.4.0] — 2026-12-17

### Ajouté

- **Virements suspects** (BF-015, BF-021, [ADR-008](docs/adr/ADR-008-fraude-bloquante-sagas.md)) : un virement de plus de 5 000 attend la décision d'un conseiller, fonds retenus. L'administrateur le valide ou le refuse avec un motif, et le client est notifié à chaque étape. #160 #163 #166
- **Alertes de fraude** (BF-015, BF-018-04) : opérations rapprochées (5 en 2 minutes) et cumul élevé (plus de 10 000 EUR en 24 h), avec un écran admin pour les traiter ou les ignorer. #168
- **Compte courant et bonus de bienvenue** (BF-021, [ADR-010](docs/adr/ADR-010-saga-initialisation-client.md)) : chaque inscription ouvre un compte crédité de 50 EUR, par une saga avec compensation. #167
- **Statistiques** (BF-014) : revenus, dépenses et évolution pour le client, annulations déduites. #161 #172
- **Tableau de bord administrateur** (BF-018-05, BF-018-06) : indicateurs globaux et surveillance des transactions. #169
- **Bénéficiaires** (BF-024-01) : carnet de bénéficiaires, utilisable depuis le formulaire de virement. #164
- **Relevés de compte** (BF-024-02) : export CSV et PDF sur une période. #165
- **Vitrine** (BF-021-09) : les virements de démonstration en attente sont refusés automatiquement chaque nuit. #168
- **Test de bout en bout** du virement suspect validé par l'administrateur. #170

### Corrigé

- **Outbox** : une panne de Kafka ne bloque plus définitivement les événements d'un compte. #173
- **Comptes de démonstration** : de mauvais mots de passe ne les verrouillent plus pour les autres visiteurs. #173
- **Notifications** : limite des flux temps réel rendue atomique, limite de débit à l'ouverture, purge après 180 jours. #173

### Déploiement

- Nouveau service `analytics-fraud-service`, à ajouter au compose de production avec `ANALYTICS_SERVICE_URL` sur la Gateway.
- Nouveaux topics : `kafka-init` doit être rejoué avant le démarrage des services. L'Auth Service consomme désormais Kafka.

## [0.3.0] — 2026-12-11

### Ajouté

- **Événements bancaires** (BF-010, [ADR-009](docs/adr/ADR-009-evenements-outbox-consommation.md)) : le Banking Service publie `AccountCreated`, `AccountClosed`, `DepositCompleted`, `WithdrawalCompleted` et `TransferCompleted`, avec le compte comme clé de partition. Contrats versionnés dans `contracts/`. #124 #126
- **Transactional Outbox** (BF-011) : les événements sont écrits dans la même transaction que l'opération, puis publiés par un planificateur qui retente avec une attente croissante. Un événement n'est jamais perdu ni publié sans opération validée. Étendue à l'Auth Service et au Customer Service. #126 #130
- **Notification Service** (BF-012) : chaque dépôt, retrait ou virement crée une notification et un email, envoyé à un Mailpit interne qui n'est jamais exposé. Une panne SMTP ne perd rien : l'envoi est retenté. Swagger disponible hors `prod-sim`. #128 #138
- **Notifications en temps réel** (BF-012-09, BF-018-01) : flux SSE routé par la Gateway, cloche avec compteur de non-lues et écran « Notifications » paginé. #131 #132
- **Consommation fiable** (BF-013) : chaque consumer est idempotent sur `eventId`, retente les erreurs temporaires et envoie les messages invalides dans `<topic>.DLT` sans bloquer la partition. Runbook de rejeu. #127 #130 #136 #139
- **Tests de bout en bout** (BF-024-03) : parcours Playwright lancés en CI sur la pile Docker Compose (connexion, dépôt avec notification en temps réel, virement). #125 #137

### Modifié

- **Mémoire** : JVM allégées dans l'image Spring commune, et Kafka passe à 768 Mo sur le serveur. #125

## [0.2.2] — 2026-12-08

### Ajouté

- **Purge des clés d'idempotence** (BF-008-11) : une tâche planifiée supprime toutes les heures les clés de plus de 24 h (`IDEMPOTENCY_RETENTION`). Une clé purgée pendant un rejeu est réservée de nouveau, au lieu de renvoyer une erreur 500.
- **Limite des virements par utilisateur** (BF-009-10) : la Gateway accepte au plus 10 virements par minute et par utilisateur (`RATE_LIMIT_TRANSFERS_PER_USER_PER_MINUTE`), en plus de la limite de 30 par IP. Changer d'adresse IP ne permet plus de sonder des IBAN.

### Modifié

- **Dépendances** : Angular 22.3.2, Vitest 5.1.2, ESLint 10.16.0, typescript-eslint 8.74.0, bucket4j 8.23.0 (Gateway), images PostgreSQL, Node 26.14.0, eclipse-temurin et Mailpit 1.34.1, actions `setup-node` 7.2.0 et `sonarqube-scan-action` 8.5.1. Également Spotless 3.12.0, springdoc 3.2.1 et kafka-ui 1.5.1. #101 #121

## [0.2.1] — 2026-11-24

### Corrigé

- **Rattrapage des fiches client** : un envoi de `UserRegistered` en échec est retenté avec une attente croissante (environ deux minutes au total), au lieu d'arrêter le rejeu. Sur le serveur, la première lecture des métadonnées de Kafka dépassait le délai de 3 s au démarrage : aucun événement n'était envoyé, et aucun client n'avait de fiche ni de comptes.

## [0.2.0] — 2026-11-23

### Ajouté

- **Customer Service** : la fiche client est créée à l'inscription, à partir de l'événement `UserRegistered`. Le client consulte et modifie son profil (`/customers/me`). L'administrateur liste, recherche et suspend les clients, mais jamais un compte de démonstration. Les événements `CustomerCreated` et `CustomerUpdated` sont publiés sur `bank.customers`. #62
- **Rattrapage des fiches client** : à chaque démarrage, l'Auth Service republie `UserRegistered` pour tous les comptes. Les comptes de démonstration, le compte admin, les inscrits d'avant la 0.2.0 et les événements perdus pendant une panne de Kafka reçoivent ainsi leur fiche. Ce rejeu tourne en arrière-plan et ne retarde pas le démarrage. #59
- **Banking Service, comptes** :
  - ouverture de comptes en EUR ou en USD, avec un numéro IBAN fictif valide, et au plus 5 comptes ouverts par client ;
  - consultation, solde et clôture d'un compte, uniquement si son solde est nul ;
  - les montants sont des décimaux exacts, sans aucun nombre à virgule flottante ;
  - le Banking Service garde une copie locale des clients, alimentée par Kafka ([ADR-004](docs/adr/ADR-004-reference-client-banking.md)). Un événement plus ancien que l'état connu est ignoré. #61 #58
- **Banking Service, opérations** (BF-008) :
  - dépôts et retraits, au plus 10 000,00 par opération et 2 décimales, sans découvert ;
  - comptabilité en partie double avec un compte technique de caisse, écritures rendues immuables par la base (triggers) ;
  - protection contre le double envoi (`Idempotency-Key`), rattachée à la personne qui agit ;
  - historique paginé et filtrable (`GET /transactions`), avec le sens de chaque opération et le compte d'en face pour un virement ;
  - écriture compensatrice, réservée à l'administrateur, avec un motif ([ADR-006](docs/adr/ADR-006-comptabilite-coherence.md)). #71
- **Banking Service, virements** (BF-009) : virement vers tout compte actif de la banque par son IBAN, dans une seule transaction, comptes verrouillés dans un ordre fixe pour éviter les blocages mutuels. #72
- **Administrateur conseiller** ([ADR-005](docs/adr/ADR-005-role-administrateur.md)) : il ouvre un compte pour un client, y dépose, y retire, fait un virement ou le clôture. Il n'a jamais de compte à son nom. Chaque opération indique qui l'a faite. Vue de la banque (`GET /accounts/summary`). #68 #71 #72
- **Vitrine** ([ADR-007](docs/adr/ADR-007-garde-fous-vitrine.md)) : `demo.client` (Camille Martin) a un compte courant avec un historique et un livret d'épargne, recréés au démarrage s'ils ont disparu. Rien n'est créé avec `DEMO_ACCOUNTS_ENABLED=false`. #75
- **Frontend, MVP 2** : détail d'un compte (dépôt, retrait, clôture, annulation par l'administrateur), « Mes opérations », virement en trois étapes, tableaux de bord du client et de l'administrateur, écran « Clients » de l'administrateur. #69 #70 #73
- **Frontend** : écrans « Mon profil » (avec nouvel essai si la fiche est encore en cours de création) et « Mes comptes », pipes de montants et de dates en français. #60
- **Contrats** : `CustomerCreated` v1, `CustomerUpdated` v1, et champ facultatif `demo` dans `UserRegistered`. #58
- **Administrateur sans fiche client** : un administrateur n'a jamais de fiche client. `UserRegistered` porte le champ facultatif `role` et le Customer Service ignore `ROLE_ADMIN` ([ADR-005](docs/adr/ADR-005-role-administrateur.md)).
- **`demo.admin` limité aux clients de démonstration** : le jeton porte le claim `demo`, et les clients réels (et leurs comptes) sont invisibles pour lui. `CustomerCreated` et `CustomerUpdated` portent le champ facultatif `demo` ([ADR-007](docs/adr/ADR-007-garde-fous-vitrine.md)).
- **Gateway** : les ouvertures de compte, dépôts, retraits, clôtures et compensations sont limités à 60 par minute et par IP (`RATE_LIMIT_OPERATIONS_PER_MINUTE`).

### Corrigé

- **Gateway** : elle transmet les en-têtes `X-Forwarded-*` des proxys de confiance (`TRUSTED_PROXIES`). L'adresse renvoyée après une création est donc l'adresse publique. #66

## [0.1.1] — 2026-11-23

### Corrigé

- Les images des services Spring se construisent à nouveau : sans `unzip`, le wrapper Maven téléchargeait le `.tar.gz`, dont l'empreinte ne correspond pas à celle vérifiée (`distributionSha256Sum`). La 0.1.0 n'a donc jamais été mise en ligne ; la 0.1.1 est la première version déployée.

## [0.1.0] — 2026-11-20

Première version publiée : **MVP 1, socle et première mise en ligne**. On peut s'inscrire, se connecter et consulter un tableau de bord. Les données bancaires (comptes, virements) arrivent en 0.2.0.

### Ajouté

- **Infrastructure**
  - Docker Compose avec PostgreSQL (une base et un utilisateur par service) et Mailpit. #6 #7
  - Kafka en mode KRaft, Kafka UI, et la création des topics. #8
  - L'enveloppe commune des événements dans `contracts/`. #9
- **API Gateway**
  - Routage `/api/**`, validation des JWT (émetteur, audience, signature), erreurs au format `ProblemDetail` et identifiant de corrélation. #11 #13
  - Limitation du débit des routes sensibles (connexion, inscription, virements) avec Bucket4j. #12
- **Auth Service**
  - Inscription, avec mots de passe hachés en BCrypt. #15
  - Connexion JWT (RS256, JWKS public), avec verrouillage temporaire après 5 échecs. #16
  - Refresh token en cookie HttpOnly, Secure et SameSite=Strict, avec rotation et révocation ([ADR-003](docs/adr/ADR-003-sessions-refresh-token.md)). #14 #17
  - Événement `UserRegistered` publié sur Kafka après chaque inscription, plus une démonstration Kafka. #10 #18
  - Compte administrateur initial créé au démarrage. #19
  - Comptes de démonstration (client et administrateur), avec des mots de passe publics affichés sur la page de connexion. `DEMO_ACCOUNTS_ENABLED=false` les désactive. #37
  - Documentation OpenAPI et Swagger UI. Elles sont désactivées en `prod-sim`. #21
- **Services métier** (squelettes) : chacun valide l'émetteur, l'audience et le rôle des JWT. #20
- **Frontend Angular 22**
  - Initialisation avec Angular Material. #22
  - Gestion de la session (JWT en mémoire), intercepteurs et guards. #27
  - Écrans de connexion et d'inscription, et tableau de bord réduit (infos du compte, sections « bientôt disponible »). #28
  - Service par Nginx dans Docker Compose. #29
- **CI/CD et déploiement**
  - CI GitHub Actions : `./mvnw verify` pour chaque service, puis lint, tests et build du frontend. #23
  - Analyse SonarQube avec la couverture. #32
  - Images Docker publiées sur GHCR à chaque fusion dans `main`, et mise en ligne sur le serveur maison via le dépôt privé `deploy-platform` ([runbook](docs/runbooks/deploiement.md)). #31 #34
- **Documentation** : ADR-001 à ADR-003, conventions, runbooks et `CLAUDE.md`. #4 #5 #38

### Modifié

- Le code de démonstration Kafka ne fait plus partie de l'artefact de production (il est passé dans `src/test`).
- Les méthodes sont nommées par un verbe, et les modèles d'auth du frontend sont passés de `shared/models` à `core/auth`.
- Passage à Spring Boot 4.2.0 et Spring Cloud 2026.0.0 en version GA (au lieu des RC2). #35
- Dans chaque couche, les classes sont rangées par fonctionnalité. #36
- Les icônes du frontend sont des fichiers SVG au lieu d'une police d'icônes. #30

### Corrigé

- Un refresh simultané depuis deux onglets ne perd plus le cookie de session. #26
- Les alertes de sécurité remontées par SonarQube sont traitées. #33
- Corrections issues de la revue de code de la release :
  - **Gateway** : la limite de débit s'applique au chemin décodé et normalisé. Un chemin encodé comme `/api/auth/%6Cogin` contournait la limite de la connexion, de l'inscription et des virements.
  - **Connexion** : chaque tentative est réservée par un `UPDATE` atomique avant la vérification du mot de passe. Des tentatives simultanées ne dépassent donc plus les 5 essais autorisés, et aucun verrou n'est tenu pendant le hachage.
  - **Sessions** : une session dure au plus 30 jours (`bankflow.refresh.max-session-age`), même si elle est renouvelée en continu ([ADR-003](docs/adr/ADR-003-sessions-refresh-token.md) §2.4).
  - **`/auth/me`** : la route refuse la session d'un compte supprimé ou désactivé, avec un message adapté.
  - **Comptes de démonstration** : ils suivent les mêmes règles que les autres comptes, mais ne peuvent jamais être désactivés définitivement (règle du domaine, contrainte en base `users_demo_always_enabled`, 409). Leurs adresses sont réservées : personne ne peut s'inscrire avec.
  - **Frontend** :
    - un visiteur anonyme ne fait plus qu'un appel de refresh au démarrage, grâce à un verrou partagé entre onglets ;
    - si l'inscription réussit mais que la connexion automatique échoue, l'utilisateur est renvoyé vers la page de connexion ;
    - les libellés de rôle sont centralisés.
  - **Déploiement et infra** :
    - le déploiement attend que la CI du commit soit verte ;
    - les images de base sont épinglées par digest ;
    - nginx ajoute HSTS et ne croit `CF-Connecting-IP` que depuis un proxy de confiance ;
    - les checkouts de la CI n'utilisent plus `persist-credentials`.
- Corrections issues de la revue globale avant mise en ligne :
  - **Jetons** : une clé de signature éphémère reçoit un `kid` unique, pour que la Gateway recharge le JWKS après un redémarrage de l'Auth Service. Un jeton expiré joint à une route publique (connexion, refresh, déconnexion) n'est plus refusé, ni par la Gateway ni par l'Auth Service.
  - **Refresh token** : le délai de grâce de 10 s ne vaut plus qu'après une rotation, pas après une déconnexion ou une révocation pour vol. Les jetons révoqués sont gardés tant que leur session peut durer, pour détecter leur réutilisation.
  - **Inscription** : les erreurs remontent sur leur champ (mot de passe de plus de 72 octets, adresse trop longue une fois normalisée) ; seul un email en double donne 409.
  - **Gateway** : le quota par IP compte un préfixe /64 en IPv6 ; un service injoignable ne remplit plus les logs de piles d'appels.
  - **Frontend** : les guards attendent un refresh en cours ; la déconnexion est propagée aux autres onglets et signale un échec du serveur ; plusieurs 401 simultanés ne redirigent qu'une fois ; accessibilité du menu (lien d'évitement, focus, `aria-expanded`).
  - **Infra** : Dependabot ne propose plus de montée majeure des images (une PostgreSQL 19 aurait démarré sur une base vide) ; healthcheck Kafka allégé ; images locales alignées sur la prod ; empreinte SHA-256 vérifiée pour Maven ; `/actuator/prometheus` n'est plus exposé.
  - **Déploiement** : le dépôt public ne détient plus de jeton vers deploy-platform, qui repère lui-même les nouvelles versions ; nginx relaie vers `bankflow-api-gateway`, un nom propre à l'application.

### Limites connues

- Comme tout compte, un compte de démonstration est bloqué 15 minutes après 5 mots de passe faux. Ses identifiants étant publics, n'importe qui peut provoquer ce blocage.
- Seuls le frontend, la Gateway, l'Auth Service, PostgreSQL et Kafka sont déployés : les routes des quatre autres services répondent 503.
- Le Customer Service, le Banking Service, le Notification Service et l'Analytics & Fraud Service ne sont que des squelettes sécurisés, sans fonctionnalité métier.

[0.2.2]: https://github.com/AnthonyPereira/bankflow/releases/tag/v0.2.2
[0.2.1]: https://github.com/AnthonyPereira/bankflow/releases/tag/v0.2.1
[0.2.0]: https://github.com/AnthonyPereira/bankflow/releases/tag/v0.2.0
[0.1.1]: https://github.com/AnthonyPereira/bankflow/releases/tag/v0.1.1
[0.1.0]: https://github.com/AnthonyPereira/bankflow/releases/tag/v0.1.0
