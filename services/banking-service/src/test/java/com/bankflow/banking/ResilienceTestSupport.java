package com.bankflow.banking;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.DockerClientFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Socle des tests de résilience (BF-019) : chaque classe de test démarre SES PROPRES conteneurs
 * Testcontainers et signe ses propres jetons. Fournit aussi la pause et la reprise d'un conteneur
 * Docker, qui simulent la panne sans détruire ses ports mappés.
 */
public abstract class ResilienceTestSupport {

    protected static final String ISSUER = "https://bankflow.local/auth";
    protected static final String AUDIENCE = "bankflow-api";

    private static final RSAKey CLE = genererCle();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static HttpServer jwks;

    private static RSAKey genererCle() {
        try {
            return new RSAKeyGenerator(2048).keyID("cle-de-test-resilience").generate();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    protected final HttpClient client = HttpClient.newHttpClient();

    /** Démarre le serveur JWKS local et renvoie son URL. */
    protected static String demarrerJwks() {
        try {
            jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            jwks.createContext(
                    "/jwks.json",
                    exchange -> {
                        var corps =
                                new JWKSet(CLE.toPublicJWK())
                                        .toString()
                                        .getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200, corps.length);
                        exchange.getResponseBody().write(corps);
                        exchange.close();
                    });
            jwks.start();
            return "http://127.0.0.1:" + jwks.getAddress().getPort() + "/jwks.json";
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    protected static void arreterJwks() {
        jwks.stop(0);
    }

    /** Suspend le conteneur Docker : ses processus sont figés, ses ports restent mappés. */
    protected static void suspendreConteneur(String containerId) {
        DockerClientFactory.instance().client().pauseContainerCmd(containerId).exec();
    }

    /** Reprise du conteneur Docker après une suspension. */
    protected static void relancerConteneur(String containerId) {
        DockerClientFactory.instance().client().unpauseContainerCmd(containerId).exec();
    }

    protected static String jeton(UUID userId) {
        try {
            var claims =
                    new JWTClaimsSet.Builder()
                            .subject(userId.toString())
                            .issuer(ISSUER)
                            .audience(AUDIENCE)
                            .claim("role", "ROLE_CLIENT")
                            .claim("demo", false)
                            .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                            .build();
            var jwt =
                    new SignedJWT(
                            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(CLE.getKeyID()).build(),
                            claims);
            jwt.sign(new RSASSASigner(CLE));
            return jwt.serialize();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    protected HttpResponse<String> envoyer(
            String methode,
            String chemin,
            String jeton,
            String corps,
            Map<String, String> entetes,
            int port)
            throws Exception {
        var requete = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + chemin));
        requete.timeout(Duration.ofSeconds(30));
        requete.header("Authorization", "Bearer " + jeton);
        if (corps != null && !entetes.containsKey("Content-Type")) {
            requete.header("Content-Type", "application/json");
        }
        entetes.forEach(requete::header);
        requete.method(
                methode,
                corps == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(corps));
        return client.send(requete.build(), HttpResponse.BodyHandlers.ofString());
    }

    protected static JsonMapper json() {
        return JSON;
    }
}
