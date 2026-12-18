package com.bankflow.notification.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationApiTestSupport;
import com.bankflow.notification.domain.notification.AdminInbox;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

class NotificationStreamIntegrationTests extends NotificationApiTestSupport {

    /** Flux ouvert, dont les lignes reçues s'accumulent dans une liste. */
    private final class OpenStream implements AutoCloseable {
        final List<String> lines = new CopyOnWriteArrayList<>();
        final HttpResponse<Stream<String>> response;
        final Thread reader;

        OpenStream(String token) throws Exception {
            response =
                    client.send(
                            requestBuilder("GET", "/notifications/stream", token)
                                    .header("Accept", "text/event-stream")
                                    .build(),
                            HttpResponse.BodyHandlers.ofLines());
            reader =
                    Thread.ofVirtual()
                            .start(() -> {
                                try (var body = response.body()) {
                                    body.forEach(lines::add);
                                } catch (RuntimeException ignored) {
                                    // Flux fermé par le test
                                }
                            });
        }

        void awaitLine(String prefix) {
            Awaitility.await()
                    .alias("ligne " + prefix + " dans " + lines)
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> lines.stream().anyMatch(line -> line.startsWith(prefix)));
        }

        @Override
        public void close() {
            reader.interrupt();
            response.body().close();
        }
    }

    @Test
    void leFluxEnvoieReadyPuisLesNotificationsDuClientSeulement() throws Exception {
        var userId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        insertContact(customerId, userId);
        var otherUser = UUID.randomUUID();
        var otherCustomer = UUID.randomUUID();
        insertContact(otherCustomer, otherUser);

        try (var mine = new OpenStream(clientToken(userId));
                var other = new OpenStream(clientToken(otherUser))) {
            assertThat(mine.response.statusCode()).isEqualTo(200);
            assertThat(mine.response.headers().firstValue("Content-Type").orElseThrow())
                    .startsWith("text/event-stream");
            assertThat(mine.response.headers().firstValue("X-Accel-Buffering")).hasValue("no");
            assertThat(mine.response.headers().firstValue("Cache-Control").orElseThrow())
                    .contains("no-cache");
            mine.awaitLine("event:ready");
            other.awaitLine("event:ready");

            var accountId = UUID.randomUUID();
            send(
                    "bank.transactions",
                    accountId.toString(),
                    depositMessage(UUID.randomUUID(), accountId, customerId));

            mine.awaitLine("event:notification");
            mine.awaitLine("data: {\"id\"");
            var data = mine.lines.stream().filter(l -> l.startsWith("data: {\"id\"")).findFirst();
            assertThat(data).isPresent();
            var id =
                    mine.lines.stream()
                            .filter(l -> l.startsWith("id:"))
                            .findFirst()
                            .orElseThrow()
                            .substring(3)
                            .strip();
            assertThat(data.get()).contains(id).contains("\"read\":false");
            assertThat(other.lines).noneMatch(line -> line.startsWith("event:notification"));
        }
    }

    @Test
    void unAdministrateurOuvreSonFluxEtUneRequeteSansJetonEstRefusee() throws Exception {
        try (var admin = new OpenStream(createAdminToken(UUID.randomUUID(), false))) {
            assertThat(admin.response.statusCode()).isEqualTo(200);
            assertThat(admin.response.headers().firstValue("Content-Type").orElseThrow())
                    .startsWith("text/event-stream");
            admin.awaitLine("event:ready");
        }
        assertThat(call("GET", "/notifications/stream", null).statusCode()).isEqualTo(401);
    }

    @Test
    void uneAlerteNonDemoArriveAuClientEtAAdminReelMaisPasAAdminDemo() throws Exception {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        insertContact(customerId, userId);

        // Les boîtes admin sont indexées par leur identifiant : le sujet du jeton est l'inbox
        try (var realAdmin = new OpenStream(createAdminToken(AdminInbox.ALL, false));
                var demoAdmin = new OpenStream(createAdminToken(AdminInbox.DEMO, true));
                var client = new OpenStream(clientToken(userId))) {
            realAdmin.awaitLine("event:ready");
            demoAdmin.awaitLine("event:ready");
            client.awaitLine("event:ready");

            send(
                    "bank.fraud-alerts",
                    customerId.toString(),
                    fraudMessage(UUID.randomUUID(), customerId, "HIGH_AMOUNT"));

            client.awaitLine("event:notification");
            realAdmin.awaitLine("event:notification");
            // Laisser un délai de diffusion avant de conclure à l'absence
            Awaitility.await().alias("délai de diffusion").atLeast(Duration.ofSeconds(2));
            assertThat(demoAdmin.lines).noneMatch(line -> line.startsWith("event:notification"));
        }
    }

    private static String fraudMessage(UUID eventId, UUID customerId, String ruleCode) {
        return """
        {"eventId":"%s","eventType":"FraudAlertDetected","eventVersion":1,\
        "occurredAt":"%s","producer":"analytics-fraud-service","payload":{\
        "alertId":"%s","customerId":"%s","ruleCode":"%s","severity":"HIGH",\
        "description":"Virement de 6000,00 EUR signalé par la règle %s"}}\
        """
                .formatted(
                        eventId,
                        Instant.now().minusSeconds(60),
                        UUID.randomUUID(),
                        customerId,
                        ruleCode,
                        ruleCode);
    }
}
