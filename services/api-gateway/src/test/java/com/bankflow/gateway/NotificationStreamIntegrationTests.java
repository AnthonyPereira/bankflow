package com.bankflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JOSEObjectType;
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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Le flux SSE du Notification Service traverse la Gateway sans être bufferisé. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class NotificationStreamIntegrationTests {

    private static final long SECOND_EVENT_DELAY_MILLIS = 3000;
    private static final RSAKey SIGNING_KEY = generateKey();
    private static final HttpServer DOWNSTREAM = startDownstream();

    private final HttpClient client = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    private int port;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        var url = "http://127.0.0.1:" + DOWNSTREAM.getAddress().getPort();
        registry.add("JWK_SET_URI", () -> url + "/.well-known/jwks.json");
        registry.add("NOTIFICATION_SERVICE_URL", () -> url);
    }

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
    }

    @Test
    void lePremierEvenementArriveAvantLaFinDuFluxEtLEnTeteAntiBufferEstTransmis() throws Exception {
        var token = createToken();
        // Échauffe la Gateway (récupération de la clé, premières connexions)
        client.send(
                request("/api/notifications/unread-count", token).build(),
                HttpResponse.BodyHandlers.ofString());

        var start = System.nanoTime();
        var response =
                client.send(
                        request("/api/notifications/stream", token)
                                .header("Accept", "text/event-stream")
                                .build(),
                        HttpResponse.BodyHandlers.ofLines());
        try (var lines = response.body()) {
            var first = lines.findFirst().orElseThrow();
            var elapsed = Duration.ofNanos(System.nanoTime() - start);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                    .startsWith("text/event-stream");
            assertThat(response.headers().firstValue("X-Accel-Buffering")).hasValue("no");
            assertThat(first).isEqualTo("event: ready");
            assertThat(elapsed).isLessThan(Duration.ofMillis(1500));
        }
    }

    private HttpRequest.Builder request(String path, String token) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .GET()
                .header("Authorization", "Bearer " + token);
    }

    private static String createToken() throws Exception {
        var expiresAt = Instant.now().plusSeconds(3600);
        var claims =
                new JWTClaimsSet.Builder()
                        .subject("6f1c2d84-7a51-4e0b-9a36-0a7d5c1e9f22")
                        .issuer("https://bankflow.local/auth")
                        .audience("bankflow-api")
                        .claim("role", "ROLE_CLIENT")
                        .issueTime(Date.from(expiresAt.minusSeconds(900)))
                        .expirationTime(Date.from(expiresAt))
                        .build();
        var header =
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID(SIGNING_KEY.getKeyID())
                        .type(JOSEObjectType.JWT)
                        .build();
        var jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(SIGNING_KEY));
        return jwt.serialize();
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("cle-de-test-sse").generate();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static HttpServer startDownstream() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", NotificationStreamIntegrationTests::handle);
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void handle(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        var path = exchange.getRequestURI().getPath();
        exchange.getRequestBody().readAllBytes();
        if (path.equals("/notifications/stream")) {
            var headers = exchange.getResponseHeaders();
            headers.add("Content-Type", "text/event-stream");
            headers.add("Cache-Control", "no-cache");
            headers.add("X-Accel-Buffering", "no");
            // Longueur 0 : réponse en morceaux, écrite au fil de l'eau
            exchange.sendResponseHeaders(200, 0);
            var out = exchange.getResponseBody();
            out.write("event: ready\ndata: {}\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                Thread.sleep(SECOND_EVENT_DELAY_MILLIS);
                out.write("event: notification\ndata: {}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException closedByClient) {
                // Le client a fermé le flux avant la fin : sans importance pour ce test
            }
            exchange.close();
            return;
        }
        byte[] body;
        if (path.equals("/.well-known/jwks.json")) {
            body =
                    new JWKSet(SIGNING_KEY.toPublicJWK())
                            .toString()
                            .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
        } else {
            body = "{}".getBytes(StandardCharsets.UTF_8);
        }
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
