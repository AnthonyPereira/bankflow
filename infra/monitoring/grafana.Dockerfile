# Image de déploiement : datasource et dashboards intégrés.
FROM grafana/grafana:12.4.17@sha256:dd99fc996790aa7d70afa503d81df867f5be799277f5b63386a3e94b6f17181b
COPY grafana/provisioning/ /etc/grafana/provisioning/
COPY grafana/dashboards/ /var/lib/grafana/dashboards/
USER 472
