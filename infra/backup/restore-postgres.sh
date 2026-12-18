#!/usr/bin/env bash
# Restauration d'une sauvegarde PostgreSQL de BankFlow (BF-023-13).
# Usage : infra/backup/restore-postgres.sh <fichier.dump> <base>
# Exemple : infra/backup/restore-postgres.sh sauvegardes-postgres/banking_db-20261218-030000.dump banking_db
# La base est réécrite (--clean --if-exists) : les données actuelles sont remplacées.
# Le nom de la base est demandé en confirmation avant toute écriture.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
COMPOSE_DIR="${COMPOSE_DIR:-$REPO_ROOT}"

if [ "$#" -ne 2 ]; then
    echo "Usage : $0 <fichier.dump> <base>" >&2
    echo "Bases possibles : auth_db customer_db banking_db notification_db analytics_db" >&2
    exit 2
fi

file="$1"
db="$2"

case "$db" in
    auth_db|customer_db|banking_db|notification_db|analytics_db) ;;
    *)
        echo "Base inconnue : $db (attendu : auth_db, customer_db, banking_db, notification_db ou analytics_db)" >&2
        exit 2
        ;;
esac

if [ ! -f "$file" ]; then
    echo "Fichier introuvable : $file" >&2
    exit 2
fi

# Chemin absolu : le script change ensuite de dossier
file="$(cd "$(dirname "$file")" && pwd)/$(basename "$file")"
cd "$COMPOSE_DIR"

echo "Restauration de $file dans $db : les données actuelles seront remplacées."
answer=""
read -r -p "Taper le nom de la base ($db) pour confirmer : " answer || true
if [ "$answer" != "$db" ]; then
    echo "Restauration annulée." >&2
    exit 1
fi
# POSTGRES_USER est lu dans le conteneur (il vient du .env, jamais du poste).
docker compose -p bankflow exec -T postgres \
    sh -c "exec pg_restore --username \"\$POSTGRES_USER\" --dbname \"$db\" --clean --if-exists --single-transaction" < "$file"

echo "Restauration terminée."
