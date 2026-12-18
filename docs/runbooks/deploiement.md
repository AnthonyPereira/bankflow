# Déploiement sur le serveur maison

BankFlow est publié sur `https://bankflow.anthonypereira.dpdns.org`. Chaque fusion dans `main` déclenche la CI et le workflow `Déploiement`. Celui-ci attend la fin de la CI du même commit, puis, **seulement si elle est verte**, construit les images et les publie sur GHCR. Le dépôt privé `AnthonyPereira/deploy-platform` interroge l'API GitHub toutes les 5 minutes environ (parfois plus, car GitHub retarde les tâches planifiées) : il repère ce run vert de `Déploiement` et met en ligne la dernière version publiée, depuis le runner du serveur. Pour forcer la mise en ligne sans attendre, lancer à la main le workflow `Déploiement` de deploy-platform (input `app=bankflow`, `version` vide ou un SHA). Aucun signal ni jeton ne part de bankflow vers deploy-platform. Un lancement manuel de `Déploiement` (Run workflow, sur `main`) reconstruit le dernier commit de `main`, avec la même attente de sa CI.

### Conditions de départ

- **Toute la CI doit réussir**, y compris le job `sonarqube` : il attend la Quality Gate SonarCloud (`sonar.qualitygate.wait=true`) et échoue si elle est rouge. Une Quality Gate rouge ou une panne de SonarCloud sur `main` bloque donc la mise en ligne, même quand les tests sont verts (marche à suivre dans le [dépannage](#dépannage)). Ce job ne tourne que si la variable `SONAR_CI_ENABLED` vaut `true` (voir `sonarqube.md`).
- **Le job `CI verte sur main` attend la CI du commit poussé** (40 minutes au plus) en interrogeant l'API GitHub. Si la CI échoue ou n'a pas fini à temps, le run s'arrête sans rien publier. Il n'utilise pas `workflow_run`, qui s'exécute avec les secrets dans le contexte d'un run pouvant venir d'une PR : le checkout ne récupère que le commit poussé sur `main`.
- **Les déploiements passent l'un après l'autre** (`concurrency: deploiement`). Si plusieurs commits arrivent sur `main` coup sur coup, GitHub ne garde qu'un run en attente : les runs intermédiaires sont annulés et le dernier commit l'emporte. Comme la CI annule aussi son run précédent sur `main`, le run de déploiement d'un commit vite remplacé finit en rouge (« La CI de <sha> a échoué (cancelled) ») : c'est attendu.
- Le lancement manuel (`workflow_dispatch`) obéit à la même règle : il attend une CI verte sur push pour le dernier commit de `main`, job `sonarqube` compris.

Ce dépôt reste public : **n'y enregistrez jamais de runner**, car une PR de fork pourrait exécuter du code sur le serveur. Le compose de production se trouve dans `apps/bankflow/` du dépôt `deploy-platform`.

Seul le frontend est routé par Traefik. Il relaie `/api` vers la Gateway, et les autres conteneurs restent sur le réseau interne.

La MVP 2 déploie le frontend, la Gateway, l'Auth Service, le Customer Service, le Banking Service, PostgreSQL et Kafka (avec `kafka-init`) : le serveur n'a que 8 Go de mémoire, et chaque service Spring est limité à 512 Mo (1 Go de plus que la MVP 1). Notification et Analytics ne sont ni construits ni lancés, et la Gateway répond 503 sur leurs routes. Chaque MVP suivante ajoutera son service à la matrice de `deploy.yml` et au compose de `deploy-platform`.

L'adresse du visiteur (quotas de la Gateway) vient de l'en-tête `CF-Connecting-IP`. Nginx ne le croit que s'il est relayé depuis un réseau privé (Traefik) : Traefik ne doit donc être joignable que par le tunnel Cloudflare.

## Première activation

Ces étapes se font une seule fois, dans cet ordre.

### 1. Sur GitHub

1. Créer un jeton **classic** avec le seul droit `read:packages`, puis l'ajouter au dépôt `deploy-platform` dans le secret `GHCR_PULL_TOKEN`.
2. Plus aucun jeton n'est nécessaire dans bankflow : supprimer le secret `DEPLOY_DISPATCH_TOKEN` s'il existe et révoquer le jeton correspondant.
3. Copier le jeton du runner : `deploy-platform` → Settings → Actions → Runners → New self-hosted runner → Linux x64, valeur après `--token`. Il reste valable une heure.

### 2. Sur le serveur

```bash
ssh <utilisateur>@<ip-du-serveur>
# Retirer la règle sudo temporaire créée pour l'opération
ajouter-runner AnthonyPereira/deploy-platform <jeton>
```

Le runner doit apparaître en vert dans Settings → Actions → Runners du dépôt `deploy-platform`.

### 3. Premier déploiement

Fusionner la release dans `main`. **Ce premier déploiement échoue normalement** dans `deploy-platform` avec un message `à définir dans ~/apps/bankflow/.env` : `deploy-app` vient de créer le fichier `.env`, mais les secrets n'y sont pas encore.

### 4. Secrets

Sur le serveur, remplacer l'adresse email puis exécuter ce bloc. Il n'écrase jamais une valeur existante.

```bash
cd ~/apps/bankflow
ADMIN_EMAIL_VOULU="admin@exemple.fr"

for nom in POSTGRES_PASSWORD AUTH_DB_PASSWORD CUSTOMER_DB_PASSWORD BANKING_DB_PASSWORD \
           NOTIFICATION_DB_PASSWORD ANALYTICS_DB_PASSWORD ADMIN_PASSWORD; do
  grep -q "^$nom=" .env || echo "$nom=$(openssl rand -hex 24)" >> .env
done
grep -q '^ADMIN_EMAIL=' .env || echo "ADMIN_EMAIL=$ADMIN_EMAIL_VOULU" >> .env
grep -q '^JWT_PRIVATE_KEY=' .env || echo "JWT_PRIVATE_KEY=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 | openssl pkcs8 -topk8 -nocrypt -outform DER | base64 -w0)" >> .env
chmod 600 .env
grep '^ADMIN_' .env
```

Noter le mot de passe administrateur affiché dans un gestionnaire de mots de passe.

### 5. Relancer

`deploy-platform` → Actions → Déploiement → Run workflow, sur `main`, avec l'application `bankflow` et le SHA complet du commit de `main`.

### 6. Vérifier

| Vérification | Résultat attendu |
|---|---|
| `https://bankflow.anthonypereira.dpdns.org` | Page de connexion |
| Inscription puis connexion | Tableau de bord |
| `https://bankflow.anthonypereira.dpdns.org/actuator/health` | Page de l'application, sans données JSON |
| `cd ~/apps/bankflow && docker compose -p bankflow ps` | Tous les services `healthy`, `kafka-init` terminé |

## Mise en ligne de la MVP 2 (customer-service et banking-service)

La matrice de `deploy.yml` publie aussi les images `customer-service` et `banking-service`. **Aucun nouveau secret n'est nécessaire** : `CUSTOMER_DB_PASSWORD` et `BANKING_DB_PASSWORD` existent déjà dans `~/apps/bankflow/.env` (étape 4) et PostgreSQL les connaît déjà.

Ordre à respecter :

1. Fusionner la release `0.2.0` dans `main`, puis attendre la fin de la CI de `main` : `deploy.yml` publie alors les images sur GHCR.
2. Fusionner la PR de `deploy-platform` qui ajoute les deux services au compose **seulement à ce moment** : la release doit être prête et les images publiées. Entre la fusion de la PR et la publication des images, un déploiement échouerait au téléchargement. Une fois la PR fusionnée, un retour arrière vers une version antérieure (`0.1.1`) échoue aussi, car le compose exige les images `customer-service` et `banking-service`, qui n'existent sur GHCR qu'à partir de la `0.2.0` : il faut alors annuler la PR de `deploy-platform`. La mise en ligne suit dans les cinq minutes (ou lancer `Déploiement` dans `deploy-platform`).

Variables à connaître (toutes ont une valeur par défaut, rien à ajouter au `.env` en temps normal) :

| Variable | Service | Effet |
|---|---|---|
| `EVENTS_REPLAY_ON_STARTUP` | Auth Service | `true` par défaut : au démarrage, l'Auth Service republie `UserRegistered` pour tous les utilisateurs, ce qui crée les profils manquants dans le Customer Service (rattrapage, ADR-004). Au premier démarrage de la MVP 2, c'est ce qui crée les profils des comptes existants. |
| `DEMO_ACCOUNTS_ENABLED` | Auth Service et Banking Service | `false` masque le tableau des comptes de démonstration et cesse de les créer, sans les désactiver. Banking Service lit la même variable pour créer les comptes bancaires de démonstration : une seule valeur pilote les deux. |

### Vérifier après la mise en ligne

| Vérification | Résultat attendu |
|---|---|
| `cd ~/apps/bankflow && docker compose -p bankflow ps` | `customer-service` et `banking-service` `healthy`, `kafka-init` terminé |
| `docker compose -p bankflow logs auth-service \| grep UserRegistered` | `UserRegistered republié pour N utilisateurs`, jamais `Rejeu de UserRegistered interrompu` |
| Connexion avec un compte de démonstration | Tableau de bord |
| `GET /api/customers/me` avec le jeton de la session | 200 avec le profil du client |
| `GET /api/accounts` avec le même jeton | 200 avec la liste des comptes |
| En-tête `Location` d'une réponse de création | Commence par `https://bankflow.anthonypereira.dpdns.org/api/` |
| `docker stats --no-stream` | Aucun conteneur près de sa limite de 512 Mo |

## Mise en ligne de la MVP 3 (notification-service)

La matrice de `deploy.yml` publie aussi l'image `notification-service`. **Aucun nouveau secret n'est nécessaire** : `NOTIFICATION_DB_PASSWORD` existe déjà dans `~/apps/bankflow/.env` (étape 4) et PostgreSQL connaît déjà `notification_user`.

La PR de `deploy-platform` ajoute au compose :

- `notification-service`, avec `MAIL_HOST: mailpit` et `MAIL_PORT: 1025` ;
- `mailpit`, sur le réseau interne seulement, **sans port publié ni route Traefik** : aucun email ne sort du serveur (BF-012-10) ;
- la limite mémoire de Kafka passée à 768 Mo, pour laisser de la place au nouveau service (3,3 Go disponibles sur 7,6 Go le 2026-12-08).

L'ordre à respecter est le même que pour la MVP 2 : fusionner la release `0.3.0` dans `main`, attendre la publication des images, puis seulement fusionner la PR de `deploy-platform`. Un retour arrière vers la `0.2.2` impose d'annuler cette PR, car l'image `notification-service` n'existe qu'à partir de la `0.3.0`.

### Vérifier après la mise en ligne

| Vérification | Résultat attendu |
|---|---|
| `cd ~/apps/bankflow && docker compose -p bankflow ps` | `notification-service` et `mailpit` `healthy` |
| Dépôt avec `demo.client` | La cloche affiche une nouvelle notification sans recharger la page |
| `docker compose -p bankflow logs notification-service \| grep DLT` | Aucune ligne |
| `docker stats --no-stream` | Kafka sous 768 Mo, aucun conteneur près de sa limite |

## Mise en ligne de la 0.4.0 (analytics-fraud-service)

Faite le 2026-12-17 : `analytics-fraud-service` est publié par `deploy.yml` et lancé par le compose de `deploy-platform`.

## Au quotidien

| Besoin | Commande |
|---|---|
| Voir l'état | `cd ~/apps/bankflow && docker compose -p bankflow ps` |
| Lire les logs | `cd ~/apps/bankflow && docker compose -p bankflow logs -f auth-service` |
| Consommation mémoire | `docker stats --no-stream` |
| Redéployer sans changer le code | `deploy-platform` → Actions → Déploiement → Run workflow |

Ne modifiez pas `~/apps/bankflow/docker-compose.yml` sur le serveur : il est remplacé à chaque déploiement. Seul `.env` y est conservé.

## Retour arrière de la 0.5.0

La migration `V7__suppression_customer_operations.sql` de l'Analytics Service supprime la table `customer_operations`, encore utilisée par la `0.4.0` (règles de fraude fenêtrées). Un retour arrière simple vers la `0.4.0` ferait donc échouer le service, et les statistiques partiraient en DLT. Avant de revenir à la `0.4.0`, recréer d'abord la table sur le serveur avec le SQL de sa migration d'origine (`services/analytics-fraud-service/src/main/resources/db/migration/V4__customer_operations.sql`) :

```sql
CREATE TABLE customer_operations (
    operation_id  UUID           PRIMARY KEY,
    customer_id   UUID           NOT NULL,
    kind          VARCHAR(16)    NOT NULL,
    amount        NUMERIC(19,4)  NOT NULL,
    currency      VARCHAR(3)     NOT NULL,
    occurred_at   TIMESTAMPTZ    NOT NULL,
    CONSTRAINT ck_customer_operations_kind CHECK (kind IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT'))
);
CREATE INDEX ix_customer_operations_customer ON customer_operations (customer_id, occurred_at);
```

Enregistrer ce SQL dans `customer_operations.sql`, puis l'exécuter dans `analytics_db` avec le compte du service, pour qu'il soit propriétaire de la table :

```bash
cd ~/apps/bankflow
docker compose -p bankflow exec -T postgres psql -U analytics_user -d analytics_db < customer_operations.sql
```

La table repart vide : elle est alimentée par la consommation des événements Kafka (`bank.transactions`, `bank.transfers`), et Flyway de la `0.4.0` la trouve existante sans réexécuter `V4`. Ne pas recréer la colonne `demo` de `customer_contacts` (ligne finale de `V4`) : elle n'a jamais été supprimée. Une fois la table recréée, suivre la [procédure générale de retour arrière](#retour-arrière).

## Retour arrière de la 1.0.0

La `0.5.0` ne connaît pas les notifications de fraude : avant d'y revenir, les supprimer, sinon la liste des notifications des clients concernés répond en erreur 500.

```bash
docker compose -p bankflow exec -T postgres psql -U bankflow_admin -d notification_db \
  -c "DELETE FROM notifications WHERE type IN ('FRAUD_ALERT','ADMIN_FRAUD_ALERT');"
```

## Retour arrière

Dans `deploy-platform` → Actions → Déploiement → Run workflow, indiquer `bankflow` et le SHA complet de la dernière version saine. Cette version reste en ligne jusqu'à la prochaine publication réussie de `main` : corrigez ensuite le problème avec un hotfix selon `CONTRIBUTING.md`, dont la fusion remettra la mise en ligne automatique en route. Pour revenir tout de suite à la dernière version publiée, relancer le même workflow avec `version` vide.

Si une nouvelle version ne démarre pas, `deploy-platform` ne la retente pas toutes les 5 minutes : le run échoue une fois, puis attend la publication suivante ou un lancement manuel.

Une migration Flyway déjà appliquée n'est pas annulée par ce retour arrière. Sauvegardez la base avant une release qui modifie le schéma :

```bash
cd ~/apps/bankflow
mkdir -p ~/sauvegardes
docker compose -p bankflow exec -T postgres pg_dump -U bankflow_admin auth_db > ~/sauvegardes/bankflow-auth-$(date +%F).sql
```

## Dépannage

| Symptôme | Cause probable |
|---|---|
| `TLS handshake timeout` ou `lookup … i/o timeout` au téléchargement des images | Réseau du serveur instable : relancer le workflow avec `bankflow` |
| `auth-service is unhealthy`, site en 404 | La Gateway et le front n'ont pas démarré : lire `docker compose -p bankflow logs auth-service`, puis relancer le workflow (suffisant le 2026-12-18) |
| Le job `mise en ligne` reste en attente | Runner arrêté ou serveur éteint |
| `à définir dans ~/apps/bankflow/.env` | Secret manquant, voir l'étape 4 |
| `denied` sur `ghcr.io` | Secret `GHCR_PULL_TOKEN` absent ou expiré |
| Images publiées mais rien n'est mis en ligne | Le workflow planifié de deploy-platform n'a pas tourné ou le runner est arrêté : vérifier ses runs, ou le lancer à la main |
| Job `sonarqube` rouge sur `main`, tests verts | Quality Gate rouge : ouvrir le lien SonarCloud du job, corriger le code par un hotfix (`CONTRIBUTING.md`) ; la fusion du correctif relance le déploiement |
| Job `sonarqube` en erreur ou en délai dépassé sans Quality Gate | Panne de SonarCloud : consulter la page de statut de SonarCloud, puis relancer le job depuis le run de CI (Re-run failed jobs). Une fois la CI verte, relancer aussi `Déploiement` (Re-run ou lancement manuel) : son job `CI verte sur main` a déjà échoué et ne repart pas seul |
| `La CI de <sha> a échoué` | Le commit de `main` n'a pas de CI verte (job `sonarqube` compris) : la rendre verte, puis relancer `Déploiement` |
| `La CI de <sha> n'est pas terminée après 40 minutes` | CI bloquée ou très lente : vérifier le run de CI, puis relancer `Déploiement` une fois qu'elle est verte |
| `CUSTOMER_NOT_FOUND` pour tous les clients, liste des comptes vide | Le rejeu de `UserRegistered` s'est arrêté (`Rejeu de UserRegistered interrompu` dans les logs de l'Auth Service) : vérifier Kafka, puis redémarrer l'Auth Service (`docker compose -p bankflow restart auth-service`) |
| Adresse en 404 | Le conteneur `frontend` n'est pas sur le réseau `web` |
| Connexion refusée en 403 | `APP_HOST` différent de l'adresse publique |

Ne changez pas `JWT_PRIVATE_KEY` sans raison : toutes les sessions en cours seraient invalidées.
