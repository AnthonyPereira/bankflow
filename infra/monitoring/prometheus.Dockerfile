# Image de déploiement : le serveur ne reçoit pas les fichiers du dépôt.
FROM prom/prometheus:v3.5.0@sha256:63805ebb8d2b3920190daf1cb14a60871b16fd38bed42b857a3182bc621f4996
COPY prometheus.yml alerts.yml /etc/prometheus/
USER nobody
