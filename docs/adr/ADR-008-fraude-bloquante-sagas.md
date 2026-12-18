# ADR-008 — Fraude bloquante et sagas

| | |
|---|---|
| **Statut** | Accepté (2026-12-08) |
| **Date** | 2026-12-08 |
| **Lots concernés** | BF-009 (virements), BF-015 (fraude), BF-018 (écrans d'administration), BF-021 (sagas) |
| **Complète** | ADR-005 (rôle de l'administrateur), ADR-006 (comptabilité et cohérence), ADR-007 (garde-fous de la vitrine) |

## 1. Contexte

Le cahier des charges prévoit une détection de fraude qui **signale** sans bloquer : le virement est exécuté, puis une alerte est créée. Pour la version finale, l'utilisateur veut un comportement plus réaliste : un virement suspect doit attendre la décision d'un conseiller avant d'être exécuté.

Aujourd'hui, un virement est une transaction PostgreSQL locale au Banking Service (BF-009-03). Le bloquer rend le processus asynchrone et le fait traverser deux services : le Banking Service, qui détient les comptes, et l'Analytics & Fraud Service, qui détient les alertes. Il faut donc une saga.

## 2. Décision

### 2.1 Règles bloquantes

- **Seule `HIGH_AMOUNT` bloque** (virement supérieur à 5 000 EUR, seuil configurable). Elle ne dépend que du virement lui-même et peut donc être évaluée **avant** l'exécution, sans état partagé.
- Les règles fenêtrées (`RAPID_SUCCESSION`, `CUMULATIVE_AMOUNT`) restent des **alertes après coup** : il faudrait sinon évaluer un historique d'un autre service avant chaque virement. Elles passent en Kafka Streams avec BF-022.
- Les dépôts et retraits ne sont jamais bloqués.

### 2.2 Saga de virement contrôlé (chorégraphie)

1. Le Banking Service reçoit `POST /transfers`. Si le montant dépasse le seuil `HIGH_AMOUNT`, il applique les mêmes contrôles qu'un virement ordinaire (comptes, solde, plafond, idempotence), puis enregistre le virement en `PENDING_REVIEW` avec une **réservation** du montant sur le compte source. Il répond `202 Accepted`.
2. Dans la même transaction, il écrit `TransferReviewRequested` dans l'outbox (BF-011).
3. L'Analytics & Fraud Service consomme l'événement, crée une alerte `HIGH_AMOUNT` et une demande de revue `OPEN`.
4. L'administrateur valide ou refuse (`POST /analytics/fraud-reviews/{id}/decision`). Le service publie `TransferReviewDecided` (`APPROVED` ou `REJECTED`, avec le motif).
5. Le Banking Service consomme la décision :
   - `APPROVED` : il lève la réservation et exécute le virement comme aujourd'hui (verrouillage ordonné, deux `Transaction`, deux `LedgerEntry`), puis passe le virement en `COMPLETED`. Si le solde ou le compte ne le permet plus (compte clôturé, par exemple), le virement passe en `REJECTED` avec le motif ;
   - `REJECTED` : il lève la réservation et passe le virement en `REJECTED`.
6. Le Notification Service informe le client à chaque étape (en attente, validé, refusé).

Le virement ordinaire, sous le seuil, reste une transaction locale **sans saga**, comme le demande le cahier des charges.

**Chorégraphie plutôt qu'orchestration** : deux participants seulement, avec un aller et un retour. Un orchestrateur ajouterait un composant sans rien simplifier.

### 2.3 Réservation des fonds

- La réservation n'est **pas une écriture comptable** : le ledger (ADR-006) ne reçoit des écritures qu'à l'exécution. Elle réduit le **solde disponible**, qui est vérifié par tous les retraits et virements suivants, sans changer le solde comptable.
- La réservation et sa levée sont protégées par le même verrou de compte que les opérations (BF-009-04).
- Un compte ne peut pas être clôturé tant qu'il porte une réservation.

### 2.4 Délai

- **Aucun délai limite** pour une décision humaine : le virement reste en `PENDING_REVIEW` jusqu'à ce qu'un administrateur décide.
- Les timeouts techniques (BF-021-05) restent nécessaires : un virement en attente dont la demande de revue n'a pas été confirmée par l'Analytics & Fraud Service est republié par l'outbox.

### 2.5 Vitrine

- `demo.admin` voit et décide les revues des **clients de démonstration seulement** (ADR-007, section 5).
- Pour qu'un visiteur ne bloque pas durablement les fonds de `demo.client` pour les suivants, les virements de démonstration encore en `PENDING_REVIEW` sont **refusés automatiquement chaque nuit** (motif « Nettoyage de la démonstration »), avec une notification.

### 2.6 Saga d'initialisation client (orchestration)

À l'inscription : `UserRegistered` → fiche client (`CustomerCreated`) → ouverture d'un compte courant (`AccountCreated`) → dépôt d'un **bonus de bienvenue** (`WelcomeBonusGranted`).

- Le bonus est un dépôt ordinaire, passé par les règles métier et le ledger, avec un libellé dédié. Son montant est configurable.
- En cas d'échec d'une étape, les étapes faites sont compensées dans l'ordre inverse : annulation du bonus, clôture du compte, désactivation de la fiche et de l'utilisateur, avec un message explicite à la connexion.
- Le choix entre chorégraphie et orchestration pour cette saga, qui a quatre étapes et trois services, est détaillé dans l'ADR de BF-021-01. L'orientation retenue est l'orchestration, depuis le Customer Service, avec un état de saga persisté.
- Les comptes de démonstration n'en bénéficient pas : leurs données restent celles de BF-009-08.

## 3. Alternatives écartées

| Alternative | Raison du rejet |
|---|---|
| Alerte seulement (cahier des charges) | Moins réaliste, et ne démontre pas de saga ni de compensation sur un cas bancaire. |
| Appel REST synchrone du Banking Service vers Fraud avant chaque virement | Couple les deux services : une panne de Fraud bloquerait tous les virements. Ne démontre pas de saga. |
| Toutes les règles bloquantes | Les règles fenêtrées demandent un historique tenu par un autre service avant chaque virement : tous les virements deviendraient asynchrones. |
| Débit immédiat puis remboursement en cas de refus | Crée des écritures comptables pour un virement qui n'a jamais eu lieu, et rend le refus visible dans l'historique. |
| Refus automatique après un délai pour tous les clients | L'utilisateur préfère qu'une décision humaine soit toujours attendue ; seule la vitrine est nettoyée. |

## 4. Conséquences

**Positives**
- Un vrai cas de saga avec compensation, et un parcours visible en démo (virement en attente, validation par `demo.admin`, notification en temps réel).
- Le virement ordinaire garde ses garanties actuelles, sans changement.

**Négatives et risques**
- `POST /transfers` peut répondre `202 Accepted` au lieu de `201 Created` : le front et les tests doivent gérer le statut `PENDING_REVIEW`.
- La notion de solde disponible apparaît : l'API des comptes et l'écran doivent montrer le solde comptable et le montant retenu.
- Sans délai limite, des fonds peuvent rester retenus longtemps chez un vrai client si personne ne décide.
- Deux services de plus participent à un virement suspect : leur indisponibilité retarde la décision, sans perte grâce à l'outbox et à l'idempotence (BF-011, BF-013).

> **Mise à jour (BF-022, 2026-12-18)** : les règles fenêtrées RAPID_SUCCESSION et CUMULATIVE_AMOUNT sont évaluées par une topologie Kafka Streams, voir [ADR-011](ADR-011-kafka-streams-regles-fenetrees.md).
