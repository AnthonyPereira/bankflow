# Image de déploiement : le serveur ne reçoit pas les fichiers du dépôt.
FROM postgres:18.7-alpine@sha256:8b91ad9fee480dd9c050dd82285299bd6922db2a7cf19afb00fdb936ec561ce5
COPY init/ /docker-entrypoint-initdb.d/
USER postgres
