# ADR-010 — Orchestration de la saga d'initialisation client

| | |
|---|---|
| **Statut** | Accepté (2026-12-17) |
| **Date** | 2026-12-17 |
| **Lots concernés** | BF-021-01 (saga d'initialisation client) |
| **Complète** | ADR-008 (fraude bloquante et sagas, § 2.6), ADR-009 (événements, outbox et consommation fiable) |

## 1. Contexte

À l'inscription, trois services doivent se coordonner : la fiche client (Customer Service), le compte courant (Banking Service) et le bonus de bienvenue (dépôt passé par les règles métier et le ledger, ADR-008 § 2.6). Une panne au milieu du parcours laisserait un client sans compte ou sans bonus, sans qu'aucun service ne sache quoi faire.

Le choix entre chorégraphie et orchestration pour cette saga de quatre étapes et trois services était renvoyé à un ADR dédié (ADR-008 § 2.6).

## 2. Décision

### 2.1 Orchestration plutôt que chorégraphie

- L'orchestration est retenue, **depuis le Customer Service** : c'est lui qui détient la fiche client et qui démarre le parcours à la création de celle-ci. Un seul service connaît l'état d'avancement, ce qui rend le parcours lisible, reprenable et testable ; une chorégraphie aurait réparti la logique de rattrapage dans les trois services, chacun devant deviner l'état des autres.
- L'état de la saga est persisté dans la table `onboarding_sagas` du Customer Service (`id`, `customer_id` unique, `user_id`, `state`, `attempts`, `updated_at`, `version`), dans la même transaction que la création de la fiche.

### 2.2 Contrat

Les commandes et réponses circulent par Kafka, avec l'enveloppe habituelle (ADR-009), la clé `customerId` et `eventVersion` 1 ; les contrats JSON sont dans `contracts/events`.

| Type | Topic | Sens |
|---|---|---|
| `OpenWelcomeAccount`, `GrantWelcomeBonus`, `CancelWelcome` | `bank.onboarding-commands` | customer → banking |
| `WelcomeAccountOpened`, `WelcomeBonusGranted`, `WelcomeStepFailed`, `WelcomeSkipped`, `WelcomeCancelled`, `WelcomeCancellationRefused` | `bank.onboarding-replies` | banking → customer |
| `OnboardingFailed` | `bank.onboarding-failures` | customer → auth |

Chaque topic a 6 partitions, une rétention de 30 jours et son `.DLT`.

### 2.3 États de la saga

`ACCOUNT_REQUESTED` → `BONUS_REQUESTED` → `COMPLETED`, et en cas d'échec `ACCOUNT_REQUESTED` ou `BONUS_REQUESTED` → `COMPENSATING` → `COMPENSATED`. Si le Banking Service refuse l'annulation (`WelcomeCancellationRefused`, compte avec fonds retenus ou solde modifié depuis le bonus), la saga passe de `COMPENSATING` à `MANUAL_REVIEW` : état terminal sans suspension du client ni notification d'échec, qui exige une décision humaine. Un client devenu inéligible en cours de parcours (compte clôturé avant le bonus, client suspendu par un admin pendant la saga) n'est pas une faute du service : le Banking Service répond `WelcomeSkipped` sans rien créditer, et la saga passe directement en `COMPLETED`, sans compensation, sans suspension ni notification d'échec.

- La saga démarre **dans la même transaction que la création de la fiche client**, à partir de `UserRegistered`, seulement quand la fiche est réellement créée (jamais sur un rejeu ou une fiche existante) et jamais pour un utilisateur de démonstration (ADR-008 : les comptes de démonstration n'en bénéficient pas). L'état initial est `ACCOUNT_REQUESTED`, avec `OpenWelcomeAccount` dans l'outbox.
- `WelcomeAccountOpened` fait passer en `BONUS_REQUESTED` et publie `GrantWelcomeBonus` ; `WelcomeBonusGranted` achève la saga (`COMPLETED`).
- `WelcomeStepFailed` fait passer en `COMPENSATING` et publie `CancelWelcome` ; le Banking Service annule ce qui a été fait dans l'ordre inverse. `WelcomeCancelled` achève la compensation : la fiche client passe en `SUSPENDED` par le service existant (`CustomerUpdated` publié) et `OnboardingFailed` est notifié à l'Auth Service, qui affichera un message explicite à la connexion.
- Toutes les transitions sont idempotentes : une réponse dupliquée est acquittée sans effet (`processed_events`), une réponse d'une autre saga ou incohérente avec l'état courant est ignorée. Un verrou optimiste (`@Version`) garantit que le planificateur n'écrase pas une saga passée `COMPLETED` entre-temps.

### 2.4 Reprise des sagas sans progrès

- Une tâche planifiée du Customer Service repère les sagas non terminales sans progrès depuis `bankflow.onboarding.stale-after` (5 minutes) et **republie la commande de l'état courant** : le Banking Service répond de façon idempotente, une republication ne crée ni compte ni bonus en double.
- Un délai dépassé ne déclenche **jamais** de compensation : une panne n'est pas un refus. Seule une réponse `WelcomeStepFailed` reçue compense. La republication continue indéfiniment ; au-delà de `bankflow.onboarding.max-attempts` tentatives (5), une alerte ERROR complète la republication.

## 3. Alternatives écartées

| Alternative | Raison du rejet |
|---|---|
| Chorégraphie (`CustomerCreated` consommé par le Banking Service, en cascade) | Aucun service ne connaît l'état global ; le rattrapage et la compensation se dispersent dans trois services, et un échec au milieu du parcours se règle à la main. |
| Appels REST synchrones du Customer Service vers le Banking Service | Une panne du Banking Service bloque les inscriptions ; la saga asynchrone par événements les retarde seulement. |
| Démarrer la saga depuis l'Auth Service | Il ne détient ni la fiche ni le client ; il devrait tout de même attendre le Customer Service, ce qui ne fait que décaler l'orchestration. |
| Compte ouvert puis bonus en une seule commande côté Banking Service | Deux étapes en une : l'échec du bonus n'est plus compensable finement et le Banking Service décide seul du bonus. |

## 4. Conséquences

**Positives**
- Un vrai cas de saga orchestrée avec compensation, demandé par ADR-008, visible en démo (inscription, compte et bonus, échec compensé).
- La reprise est automatique : une saga bloquée est republiée, une compensation ne s'arrête jamais en silence.
- L'Auth Service peut désactiver le compte et afficher un message clair quand l'initialisation a échoué.

**Négatives et risques**
- Le Customer Service porte l'état de la saga : sa base contient une table de plus, et sa disponibilité conditionne le parcours (une panne retarde, sans perte grâce à l'outbox et à l'idempotence).
- Tant qu'une saga n'est pas terminée, le client peut voir une fiche sans compte ; la compensation le suspend avec un message explicite, mais le délai dépend de la reprise planifiée.
- Les comptes de démonstration sont exclus du bonus : la vitrine garde ses données de démonstration dédiées (BF-009-08).
