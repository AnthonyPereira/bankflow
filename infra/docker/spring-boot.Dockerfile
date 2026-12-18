# syntax=docker/dockerfile:1
# Image générique des services Spring Boot (BF-002-07).
# Le contexte de build est le dossier du service : services/<service>.

FROM eclipse-temurin:27-jdk@sha256:aa7488aba88894cbf34bd8f278353741e7382aaa8e53599a21b74dde45bf5351 AS build
WORKDIR /build
# Sans unzip, le wrapper Maven télécharge le .tar.gz au lieu du .zip, dont l'empreinte SHA-256 est
# vérifiée (distributionSha256Sum) : unzip garde la même archive qu'en CI et sous Windows
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*
COPY . .
# Le cache évite de retélécharger les dépendances Maven à chaque build. Il est verrouillé : avec des
# images construites en parallèle, les wrappers installent sinon Maven au même endroit en même temps
RUN --mount=type=cache,target=/root/.m2,sharing=locked sh ./mvnw -B -ntp package -Dmaven.test.skip=true \
    && cp target/*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --destination /extracted

FROM eclipse-temurin:27-jre@sha256:e75a6c838b4ae25e225bd1c3d9cec1e705a2f451ab766b14315b93882623267d
RUN groupadd --system --gid 10001 bankflow \
    && useradd --system --uid 10001 --gid bankflow --no-create-home bankflow
WORKDIR /app
# Une couche par type de contenu : seule l'application change d'un build à l'autre
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
COPY <<'SCRIPT' /app/healthcheck.sh
#!/bin/bash
# L'image ne contient ni curl ni wget : la requête passe par le TCP intégré à bash
exec 3<>"/dev/tcp/127.0.0.1/${SERVER_PORT:-8080}" || exit 1
printf 'GET /actuator/health/readiness HTTP/1.0\r\nHost: localhost\r\n\r\n' >&3
grep -q '"status":"UP"' <&3
SCRIPT
USER bankflow
# Empreinte réduite pour le serveur maison (8 Go partagés) : GC série, pile et cache de code
# plus petits ; le tas reste proportionnel à la limite mémoire du conteneur
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=64m -XX:MaxMetaspaceSize=192m -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=10s --timeout=5s --start-period=240s --retries=6 CMD ["bash", "/app/healthcheck.sh"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
