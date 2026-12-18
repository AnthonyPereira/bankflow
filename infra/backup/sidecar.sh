#!/bin/sh
# Sauvegarde toutes les bases au démarrage puis toutes les 24 h ; garde 14 jours dans /backups.
# Connexion par les variables PGHOST, PGUSER et PGPASSWORD.
set -u
umask 077
while true; do
    horodatage=$(date +%Y%m%d-%H%M%S)
    for base in auth_db customer_db banking_db notification_db analytics_db; do
        fichier="/backups/$base-$horodatage.dump"
        if pg_dump -Fc -f "$fichier.part" "$base" && mv "$fichier.part" "$fichier"; then
            # La rotation ne s'applique qu'à une base qui vient d'être sauvegardée
            find /backups -name "$base-*.dump" -mtime +14 -delete
            echo "Sauvegarde de $base réussie"
        else
            rm -f "$fichier.part"
            echo "ERREUR : sauvegarde de $base en échec" >&2
        fi
    done
    sleep 86400
done
