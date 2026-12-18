# Runbook — Sauvegardes PostgreSQL (BF-023-13)

Deux scripts bash dans [`infra/backup/`](../../infra/backup/) : sauvegarde et restauration des cinq bases de données, via le conteneur `postgres` du compose (`docker compose -p bankflow exec -T postgres`). Les commandes utilisent l'administrateur PostgreSQL : Compose lit `POSTGRES_USER` dans le `.env` et le transmet au conteneur, où le script le reprend. Les bases, chacune possédée par son utilisateur de service, sont créées par `infra/postgres/init/01-create-databases.sh`.

| Base | Service |
|---|---|
| `auth_db` | auth-service |
| `customer_db` | customer-service |
| `banking_db` | banking-service |
| `notification_db` | notification-service |
| `analytics_db` | analytics-fraud-service |

## Sauvegarde

```bash
infra/backup/backup-postgres.sh              # défaut : <racine du dépôt>/sauvegardes-postgres
infra/backup/backup-postgres.sh /chemin/dossier
```

- Un fichier compressé horodaté par base (`<base>-<AAAAMMJJ>-<HHMMSS>.dump`, format `pg_dump` personnalisé `-Fc`).
- Permissions restreintes (`umask 077` : seul le propriétaire lit et écrit).
- Un fichier temporaire n'est renommé qu'après un `pg_dump` réussi : en cas d'échec, aucun fichier tronqué n'est conservé, et le script sort avec un code non nul.
- Rotation : les fichiers `<base>-<AAAAMMJJ>-<HHMMSS>.dump` de plus de `RETENTION_DAYS` jours (14 par défaut) sont supprimés, seulement pour une base dont la sauvegarde du jour a réussi. Les autres fichiers du dossier sont conservés.
- Variables : `BACKUP_DIR`, `RETENTION_DAYS`, `COMPOSE_DIR` (défaut : racine du dépôt).
- Docker doit être démarré et le compose `bankflow` lancé. Compose exige le `.env` à côté du `docker-compose.yml` (`COMPOSE_DIR`).
- Les dumps contiennent des données (adresses email, hachages de mots de passe) : le dossier par défaut est ignoré par Git, mais ne jamais forcer son ajout (dépôt public). Préférer un dossier hors du dépôt.

## Planification (cron)

Exemple : chaque nuit à 03h00, avec rotation de 14 jours :

```cron
0 3 * * * cd /chemin/vers/bankflow && RETENTION_DAYS=14 infra/backup/backup-postgres.sh /chemin/hors/depot >> "$HOME/bankflow-backup.log" 2>&1
```

En cas d'échec, le script sort avec un code non nul : le consulter dans le journal ou le relier à une notification (`|| mail …`, webhook…). `docker` doit être dans le `PATH` réduit de cron, et l'utilisateur de la tâche doit avoir accès à Docker.

Sur le serveur maison, la pile est décrite par le compose du dépôt privé `deploy-platform`, pas par celui-ci : avant de planifier, vérifier le dossier à donner dans `COMPOSE_DIR`, le nom de projet (`-p bankflow` est fixé dans les scripts) et le service `postgres`.

## Restauration

La restauration demande le fichier et la base en argument, puis le nom de la base au clavier pour confirmer. Elle **remplace** les données actuelles (`--clean --if-exists`), en une seule transaction : en cas d'erreur, rien n'est modifié.

```bash
infra/backup/restore-postgres.sh sauvegardes-postgres/banking_db-20261218-030000.dump banking_db
```

- La base doit exister (elle existe dès que le volume PostgreSQL a été initialisé) et aucun service ne doit écrire pendant la restauration : arrêter d'abord le service concerné (`docker compose stop banking-service`), restaurer, puis relancer.
- `--clean` ne supprime que les objets présents dans le dump. Si le schéma a reçu des migrations Flyway depuis la sauvegarde, les tables ajoutées restent et la migration peut échouer au redémarrage : restaurer alors dans une base recréée vide.
- Une restauration revient en arrière pour **une seule base**. Les autres services et Kafka ne reculent pas : ce qui a été écrit depuis la sauvegarde est perdu pour ce service, mais peut rester visible ailleurs. Les offsets déjà validés ne sont pas relus automatiquement ; pour rejouer les messages encore présents dans les topics, voir [reset-offsets.md](reset-offsets.md). Les événements `PENDING` contenus dans le dump seront republiés.

## Sur le serveur

En production, le conteneur `backup` sauvegarde les cinq bases à son démarrage puis toutes les 24 h dans le volume `postgres-backups` (14 jours conservés). Ce volume est sur le même disque que la base : il protège d'une erreur de manipulation, pas d'une panne du disque.

```bash
docker compose -p bankflow exec backup ls -lh /backups
docker compose -p bankflow exec backup sh -c 'pg_restore --clean --if-exists --single-transaction -d auth_db /backups/<fichier>.dump'
```
