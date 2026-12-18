# Sauvegarde nocturne des bases sur le serveur (voir docs/runbooks/sauvegardes.md).
FROM postgres:18.7-alpine@sha256:160c9d77c84f677c94b26bd4756374f9e5a482a2d225b727776e4d8ad864bf58
COPY --chmod=755 sidecar.sh /usr/local/bin/sauvegarde-nocturne
RUN mkdir /backups && chown postgres:postgres /backups
USER postgres
ENTRYPOINT ["sauvegarde-nocturne"]
