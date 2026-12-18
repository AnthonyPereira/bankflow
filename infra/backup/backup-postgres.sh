#!/usr/bin/env bash
# Sauvegarde PostgreSQL de BankFlow (BF-023-13) : un fichier compressé par base.
# À lancer depuis le poste ou le serveur, Docker devant être démarré.
# Usage : infra/backup/backup-postgres.sh [dossier_de_sauvegarde]
# Variables : BACKUP_DIR (dossier, défaut ./sauvegardes-postgres depuis la racine du dépôt),
#             RETENTION_DAYS (défaut 14), COMPOSE_DIR (défaut racine du dépôt).
set -euo pipefail
umask 077

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
COMPOSE_DIR="${COMPOSE_DIR:-$REPO_ROOT}"
BACKUP_DIR="${1:-${BACKUP_DIR:-$COMPOSE_DIR/sauvegardes-postgres}}"
RETENTION_DAYS="${RETENTION_DAYS:-14}"

# Bases créées par infra/postgres/init/01-create-databases.sh
DATABASES=(auth_db customer_db banking_db notification_db analytics_db)

STAMP="$(date +%Y%m%d-%H%M%S)"
mkdir -p "$BACKUP_DIR"
# Chemin absolu : le script change ensuite de dossier
BACKUP_DIR="$(cd "$BACKUP_DIR" && pwd)"

cd "$COMPOSE_DIR"

failed=0
for db in "${DATABASES[@]}"; do
    target="$BACKUP_DIR/${db}-${STAMP}.dump"
    temp="$target.partiel"
    echo "Sauvegarde de $db..."
    # -Fc : format personnalisé compressé. Le fichier temporaire n'est renommé
    # qu'après un pg_dump réussi : aucun fichier tronqué n'est conservé.
    # POSTGRES_USER est lu dans le conteneur (il vient du .env, jamais du poste).
    if docker compose -p bankflow exec -T postgres \
        sh -c "exec pg_dump --username \"\$POSTGRES_USER\" --format=custom \"$db\"" > "$temp"; then
        mv "$temp" "$target"
        echo "  -> $target"
        # Rotation : seulement après une sauvegarde réussie de cette base, et seulement
        # ses fichiers (<base>-AAAAMMJJ-HHMMSS.dump)
        find "$BACKUP_DIR" -maxdepth 1 -type f -name "${db}-????????-??????.dump" \
            -mtime "+$RETENTION_DAYS" -delete
    else
        rm -f "$temp"
        echo "  ÉCHEC de la sauvegarde de $db" >&2
        failed=1
    fi
done

if [ "$failed" -ne 0 ]; then
    echo "Au moins une base n'a pas été sauvegardée." >&2
    exit 1
fi
echo "Sauvegardes terminées dans $BACKUP_DIR."
