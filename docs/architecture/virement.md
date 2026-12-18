# Déroulé d'un virement

Mise à jour du 2026-12-18, version `0.5.0`. Un virement est **une seule requête HTTP**, traitée par le Banking Service **dans une seule transaction PostgreSQL**. Il ne passe ni par un appel HTTP vers un autre service, ni par une base partagée. En revanche, depuis la `0.4.0` ([ADR-008](../adr/ADR-008-fraude-bloquante-sagas.md)), un virement au-dessus du seuil de revue (5 000,00, `bankflow.transfers.review-threshold`) part en **saga de revue** par Kafka (section ci-dessous) ; les autres sont publiés dans `bank.transfers` par l'outbox après le commit. Les règles comptables sont dans l'[ADR-006](../adr/ADR-006-comptabilite-coherence.md), le rôle de l'administrateur dans l'[ADR-005](../adr/ADR-005-role-administrateur.md) et les plafonds dans l'[ADR-007](../adr/ADR-007-garde-fous-vitrine.md).

## Diagramme de séquence

```mermaid
sequenceDiagram
    autonumber
    actor U as Utilisateur
    participant F as Front (transfer.ts)
    participant G as API Gateway
    participant C as TransferController
    participant I as IdempotencyExecutor
    participant S as TransferService
    participant DB as banking_db

    U->>F: formulaire puis récapitulatif
    F->>F: clé d'idempotence = crypto.randomUUID()
    U->>F: confirme
    F->>G: POST /api/transfers + Idempotency-Key
    G->>G: vérifie le JWT, limite à 30/min par IP et 10/min par utilisateur
    G->>C: POST /transfers + X-User-Id, X-User-Role
    C->>C: valide le corps, la clé, calcule l'empreinte

    rect rgba(128, 128, 128, 0.12)
    Note over I,DB: une seule transaction SQL
    C->>I: execute(userId, clé, empreinte)
    I->>DB: INSERT idempotency_keys ON CONFLICT DO NOTHING
    alt clé déjà utilisée
        DB-->>I: 0 ligne insérée
        I->>DB: SELECT la réponse enregistrée
        I-->>C: même empreinte : réponse enregistrée<br/>sinon 422 IDEMPOTENCY_KEY_REUSED
    else clé nouvelle
        I->>S: createTransfer(...)
        S->>DB: id du compte destinataire, par IBAN
        S->>DB: SELECT … FOR UPDATE des 2 comptes,<br/>dans l'ordre croissant des UUID
        S->>S: contrôles (accès, destination, suspension,<br/>clôture, devise, solde)
        S->>DB: soldes : source −X, destination +X
        S->>DB: transfers (COMPLETED)
        S->>DB: transactions TRANSFER_OUT et TRANSFER_IN
        S->>DB: ledger_entries : débit source, crédit destination
        S-->>I: virement
        I->>DB: UPDATE idempotency_keys (réponse 201)
    end
    I-->>C: réponse
    end

    C-->>G: 201 Created + Location /transfers/{id}
    G-->>F: 201
    F->>F: oublie la clé, recharge les soldes
    F-->>U: virement effectué
```

## Contrôles, dans l'ordre

Ils sont faits par `TransferService.createTransfer`, une fois les deux comptes verrouillés.

| # | Contrôle | Refus |
|---|---|---|
| 1 | Le compte source existe | 404 `ACCOUNT_NOT_FOUND` |
| 2 | La source est visible pour l'acteur : ses propres comptes pour un client, tous les comptes pour un administrateur, les clients de démo seulement pour `demo.admin` | 404 `ACCOUNT_NOT_FOUND`, pour ne pas révéler que le compte existe |
| 3 | La destination existe et n'est pas clôturée | 404 `DESTINATION_ACCOUNT_NOT_FOUND` |
| 4 | La source et la destination sont deux comptes différents | 400, erreur sur le champ `destinationIban` |
| 5 | Le client de la source n'est pas suspendu (projection `customer_refs`) | 403 `CUSTOMER_SUSPENDED` |
| 6 | La source n'est pas clôturée | 409 `ACCOUNT_CLOSED` |
| 7 | Les deux comptes ont la même devise | 409 `CURRENCY_MISMATCH` |
| 8 | Le solde suffit | 409 `INSUFFICIENT_FUNDS` |

Avant d'arriver là, `TransferRequest` a déjà vérifié le corps de la requête :
- l'IBAN est normalisé, avec 34 caractères au plus ;
- le montant est positif, avec 2 décimales au plus et 10 000,00 au maximum ;
- la description fait 140 caractères au plus.

L'en-tête `Idempotency-Key` est obligatoire : 1 à 64 caractères parmi `[A-Za-z0-9_-]`. Le compte destinataire peut appartenir à n'importe quel client.

## Idempotence

| Cas | Résultat |
|---|---|
| Clé nouvelle | Elle est réservée, le virement s'exécute et la réponse est enregistrée avec la clé |
| Même clé, même empreinte | Le virement n'est pas refait, la réponse enregistrée est renvoyée |
| Même clé, autre empreinte | 422 `IDEMPOTENCY_KEY_REUSED` |
| Deux requêtes simultanées avec la même clé | La seconde attend sur l'index unique que la première soit validée, puis renvoie sa réponse |
| Refus métier | Tout est annulé, réservation de la clé comprise, et la clé peut être réessayée |

Les clés sont propres à chaque personne : `(actor_user_id, idempotency_key)`.

Côté front, la clé est créée au récapitulatif. Elle est **gardée** après une erreur réseau ou une 5xx, pour qu'un nouvel essai ne fasse pas un deuxième virement. Elle est **oubliée** après un succès ou un refus définitif (4xx).

## Pourquoi verrouiller dans l'ordre des UUID

Sans ordre fixe, deux virements croisés peuvent se bloquer l'un l'autre (interblocage) :

```mermaid
sequenceDiagram
    participant T1 as Virement A → B
    participant DB as PostgreSQL
    participant T2 as Virement B → A
    Note over T1,T2: Sans ordre fixe
    T1->>DB: verrouille A
    T2->>DB: verrouille B
    T1-->>DB: attend B
    T2-->>DB: attend A (interblocage)
    Note over T1,T2: Avec l'ordre des UUID (A < B)
    T1->>DB: verrouille A, puis B
    T2-->>DB: attend A
    T1->>DB: COMMIT
    T2->>DB: verrouille A, puis B
```

## Écritures produites

Un virement de X entre deux comptes produit, dans une même transaction :

| Table | Lignes |
|---|---|
| `accounts` | Le solde de la source baisse de X, celui de la destination monte de X |
| `transfers` | 1 ligne `COMPLETED`, avec l'acteur : le client, ou l'administrateur agissant pour lui |
| `transactions` | 2 lignes : `TRANSFER_OUT` sur la source et `TRANSFER_IN` sur la destination, chacune avec le solde après l'opération |
| `ledger_entries` | 2 lignes qui s'équilibrent : un débit de X sur la source et un crédit de X sur la destination. Le compte technique `CASH` n'intervient pas |
| `idempotency_keys` | 1 ligne avec la réponse 201 |

La base refuse aussi les incohérences par elle-même, grâce aux contraintes de `V2__create_banking_schema.sql` :
- `balance >= 0` ;
- `amount > 0` ;
- `source_account_id <> destination_account_id`.

## Consultation

`GET /transfers/{id}` est permis au titulaire de la source, au titulaire de la destination et à l'administrateur. Les autres reçoivent une 404.

## Virement en attente de revue (ADR-008)

Si le montant dépasse le seuil, `TransferService.createTransfer` ne débite rien : il réserve les fonds sur le compte source (`hold`), enregistre le virement en `PENDING_REVIEW` et écrit `TransferReviewRequested` dans l'outbox, dans la même transaction. La réponse est `202 Accepted`. L'Analytics & Fraud Service crée l'alerte `HIGH_AMOUNT` et une revue `OPEN`, puis l'administrateur décide :

- **APPROVED** (et contrôles d'exécution encore valables) : le Banking Service lève la réservation, débite la source, crédite la destination, écrit les deux transactions et le ledger, passe le virement en `COMPLETED` et publie `TransferCompleted` (outbox).
- **REJECTED**, ou contrôles d'exécution en échec (destination clôturée, client suspendu) : la réservation est levée, le virement passe en `REJECTED` avec un `reasonCode`, et `TransferRejected` est publié sur `bank.transfer-outcomes` (outbox).

La première décision traitée pour un virement gagne : une décision contradictoire suivante est acquittée sans effet. Le diagramme complet est dans [flux-evenements.md](../kafka/flux-evenements.md#saga-de-virement-contrôlé-adr-008).

## Limites connues

- **`bank.accounts` n'a pas de consommateur** : le topic est publié et gardé, mais rien ne le lit encore.
- Les règles fenêtrées (`RAPID_SUCCESSION`, `CUMULATIVE_AMOUNT`) observent après coup : elles ne bloquent jamais un virement ([ADR-011](../adr/ADR-011-kafka-streams-regles-fenetrees.md)).
