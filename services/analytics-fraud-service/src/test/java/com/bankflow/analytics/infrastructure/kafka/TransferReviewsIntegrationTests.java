package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsTestSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Consommation de {@code bank.transfer-reviews} : la revue OPEN et l'alerte HIGH_AMOUNT
 * apparaissent, l'événement {@code FraudAlertDetected} part dans l'outbox, un rejeu ne duplique
 * rien, un message invalide part en DLT.
 */
@AutoConfigureMetrics
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TransferReviewsIntegrationTests extends AnalyticsTestSupport {

    @Value("${local.server.port}")
    private int port;

    @Test
    void uneDemandeDeRevueCreeLaRevueEtLAlerte() throws Exception {
        var transferId = UUID.randomUUID();
        var sourceAccount = UUID.randomUUID();
        var sourceCustomer = UUID.randomUUID();
        var destinationAccount = UUID.randomUUID();
        var destinationCustomer = UUID.randomUUID();

        send(
                "bank.transfer-reviews",
                sourceAccount.toString(),
                reviewMessage(
                        UUID.randomUUID(),
                        transferId,
                        sourceAccount,
                        sourceCustomer,
                        destinationAccount,
                        destinationCustomer,
                        "6000.00",
                        true));

        awaitTrue(() -> countReviews(transferId) == 1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM transfer_reviews WHERE transfer_id = ?",
                                String.class,
                                transferId))
                .isEqualTo("OPEN");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT amount::text FROM transfer_reviews WHERE transfer_id = ?",
                                String.class,
                                transferId))
                .isEqualTo("6000.0000");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT demo FROM transfer_reviews WHERE transfer_id = ?",
                                Boolean.class,
                                transferId))
                .isTrue();
        assertThat(countAlerts(transferId)).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT rule_code FROM fraud_alerts WHERE transfer_id = ?",
                                String.class,
                                transferId))
                .isEqualTo("HIGH_AMOUNT");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT severity FROM fraud_alerts WHERE transfer_id = ?",
                                String.class,
                                transferId))
                .isEqualTo("HIGH");
        // L'événement FraudAlertDetected part dans l'outbox, lié à l'alerte du virement
        assertThat(countOutboxFraudAlerts(transferId)).isEqualTo(1);
        var row =
                jdbc.queryForMap(
                        "SELECT topic, payload::text AS payload FROM outbox_events"
                                + " WHERE event_type = 'FraudAlertDetected' AND payload->>'alertId'"
                                + " = (SELECT id::text FROM fraud_alerts WHERE transfer_id = ?)",
                        transferId);
        assertThat(row.get("topic")).isEqualTo("bank.fraud-alerts");
        assertThat((String) row.get("payload"))
                .contains("\"ruleCode\": \"HIGH_AMOUNT\"")
                .contains("\"severity\": \"HIGH\"")
                .contains(sourceCustomer.toString());
    }

    @Test
    void leChampDemoAbsentVautFaux() throws Exception {
        var transferId = UUID.randomUUID();
        var message =
                reviewMessage(
                        UUID.randomUUID(),
                        transferId,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "5000.01",
                        null);
        send("bank.transfer-reviews", transferId.toString(), message);

        awaitTrue(() -> countReviews(transferId) == 1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT demo FROM transfer_reviews WHERE transfer_id = ?",
                                Boolean.class,
                                transferId))
                .isFalse();
    }

    @Test
    void leMemeEventIdRejeteNeCreePasDeDoublon() throws Exception {
        var transferId = UUID.randomUUID();
        var message =
                reviewMessage(
                        UUID.randomUUID(),
                        transferId,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "6000.00",
                        false);
        send("bank.transfer-reviews", transferId.toString(), message);
        send("bank.transfer-reviews", transferId.toString(), message);

        awaitTrue(() -> countReviews(transferId) == 1);
        assertThat(countAlerts(transferId)).isEqualTo(1);
        // Le rejeu ne duplique pas l'événement FraudAlertDetected dans l'outbox
        assertThat(countOutboxFraudAlerts(transferId)).isEqualTo(1);
    }

    @Test
    void unTypeInconnuVaEnDltEtLeSuivantEstTraite() throws Exception {
        var key = UUID.randomUUID().toString();
        var unknown =
                """
                {"eventId":"%s","eventType":"TransferUnknown","eventVersion":1,\
                "occurredAt":"%s","producer":"banking-service","payload":{}}\
                """
                        .formatted(UUID.randomUUID(), T1);
        send("bank.transfer-reviews", key, unknown);

        var transferId = UUID.randomUUID();
        send(
                "bank.transfer-reviews",
                transferId.toString(),
                reviewMessage(
                        UUID.randomUUID(),
                        transferId,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "6000.00",
                        false));

        awaitTrue(() -> countReviews(transferId) == 1);
        awaitTrue(() ->
                readDlt("bank.transfer-reviews.DLT").stream()
                        .anyMatch(value -> value.contains("TransferUnknown")));
        // Chaque message envoyé en DLT incrémente le compteur avec son topic de destination
        assertThat(prometheus())
                .contains("bankflow_dlt_messages_total{topic=\"bank.transfer-reviews.DLT\"}");
    }

    /** Sortie du point Prometheus du service, accessible sans jeton. */
    private String prometheus() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var response =
                    client.send(
                            HttpRequest.newBuilder(
                                            URI.create(
                                                    "http://127.0.0.1:"
                                                            + port
                                                            + "/actuator/prometheus"))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        }
    }

    private int countReviews(UUID transferId) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM transfer_reviews WHERE transfer_id = ?",
                        Long.class,
                        transferId);
        return count != null ? count.intValue() : 0;
    }

    private int countAlerts(UUID transferId) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM fraud_alerts WHERE transfer_id = ?",
                        Long.class,
                        transferId);
        return count != null ? count.intValue() : 0;
    }

    private int countOutboxFraudAlerts(UUID transferId) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE event_type ="
                                + " 'FraudAlertDetected' AND payload->>'alertId' = (SELECT"
                                + " id::text FROM fraud_alerts WHERE transfer_id = ?)",
                        Long.class,
                        transferId);
        return count != null ? count.intValue() : 0;
    }

    private static String reviewMessage(
            UUID eventId,
            UUID transferId,
            UUID sourceAccount,
            UUID sourceCustomer,
            UUID destinationAccount,
            UUID destinationCustomer,
            String amount,
            Boolean demo) {
        var demoField = demo == null ? "" : "\"demo\":" + demo + ",";
        return """
        {"eventId":"%s","eventType":"TransferReviewRequested","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"%s",\
        "currency":"EUR","performedByRole":"CLIENT",%s"note":null}}\
        """
                .formatted(
                        eventId,
                        T1,
                        transferId,
                        sourceAccount,
                        sourceCustomer,
                        destinationAccount,
                        destinationCustomer,
                        amount,
                        demoField);
    }
}
