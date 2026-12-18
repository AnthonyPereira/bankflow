package com.bankflow.notification;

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
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** Socle des tests d'API : serveur réel sur un port libre et JWT signés par une clé de test. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class NotificationApiTestSupport extends NotificationTestSupport {

    private static final RSAKey KEY = generateKey();
    private static final HttpServer JWKS = startJwksServer();

    protected final HttpClient client = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    protected int port;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "JWK_SET_URI",
                () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/jwks.json");
    }

    protected URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    protected HttpResponse<String> call(String method, String path, String token) throws Exception {
        return client.send(
                requestBuilder(method, path, token).build(), HttpResponse.BodyHandlers.ofString());
    }

    protected HttpRequest.Builder requestBuilder(String method, String path, String token) {
        var builder =
                HttpRequest.newBuilder(uri(path))
                        .method(method, HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    protected JsonNode json(HttpResponse<String> response) {
        return objectMapper.readTree(response.body());
    }

    protected static String clientToken(UUID userId) {
        return createToken(userId, "ROLE_CLIENT", Duration.ofMinutes(5));
    }

    /**
     * Jeton d'administrateur ; {@code demo} porte le claim de l'administrateur de démonstration.
     */
    protected static String createAdminToken(UUID userId, boolean demo) {
        return createToken(userId, "ROLE_ADMIN", Duration.ofMinutes(5), demo);
    }

    protected static String createToken(UUID userId, String role, Duration lifetime) {
        return createToken(userId, role, lifetime, false);
    }

    protected static String createToken(UUID userId, String role, Duration lifetime, boolean demo) {
        try {
            var builder =
                    new JWTClaimsSet.Builder()
                            .subject(userId.toString())
                            .issuer("https://bankflow.local/auth")
                            .audience("bankflow-api")
                            .claim("role", role);
            if (demo) {
                builder.claim("demo", true);
            }
            var claims = builder.expirationTime(Date.from(Instant.now().plus(lifetime))).build();
            var jwt =
                    new SignedJWT(
                            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                            claims);
            jwt.sign(new RSASSASigner(KEY));
            return jwt.serialize();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("cle-de-test-api").generate();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static HttpServer startJwksServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/jwks.json",
                    exchange -> {
                        var body =
                                new JWKSet(KEY.toPublicJWK())
                                        .toString()
                                        .getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200, body.length);
                        exchange.getResponseBody().write(body);
                        exchange.close();
                    });
            // Threads démon : le serveur reste ouvert pour toutes les classes sans bloquer la JVM
            server.setExecutor(
                    java.util.concurrent.Executors.newCachedThreadPool(task -> {
                        var thread = new Thread(task, "jwks-test");
                        thread.setDaemon(true);
                        return thread;
                    }));
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
