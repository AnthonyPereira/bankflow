# Image de déploiement : le serveur ne reçoit pas les fichiers du dépôt.
FROM postgres:18.7-alpine@sha256:160c9d77c84f677c94b26bd4756374f9e5a482a2d225b727776e4d8ad864bf58
COPY init/ /docker-entrypoint-initdb.d/
USER postgres
