package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsTestSupport;
import com.bankflow.analytics.application.fraud.FraudDetectionRecorder;
import com.bankflow.analytics.application.fraud.model.FraudDetection;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Règles de fraude fenêtrées (BF-022) de bout en bout : la topologie Kafka Streams crée une alerte
 * par client, règle et tranche, l'événement {@code FraudAlertDetected} part dans l'outbox, un rejeu
 * ne duplique rien. Les cas de calcul détaillés sont dans {@code FraudStreamsTopologyTests}.
 */
class FraudRulesIntegrationTests extends AnalyticsTestSupport {

    @Autowired private FraudDetectionRecorder recorder;

    @Test
    void cinqOperationsEnDeuxMinutesDeclenchentUneSeuleAlerteRapidSuccession() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1);
        sendDeposit(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(30));
        sendTransferOut(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(60));
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(90));
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(110));

        awaitTrue(() -> countAlerts(customerId, "RAPID_SUCCESSION") == 1);
        var alert =
                jdbc.queryForMap(
                        "SELECT severity, status, demo, description FROM fraud_alerts"
                                + " WHERE customer_id = ? AND rule_code = 'RAPID_SUCCESSION'",
                        customerId);
        assertThat(alert.get("severity")).isEqualTo("MEDIUM");
        assertThat(alert.get("status")).isEqualTo("OPEN");
        assertThat((Boolean) alert.get("demo")).isFalse();
    }

    @Test
    void unCumulDeRetraitsEtVirementsAuDelaDuPlafondDeclencheCumulativeAmount() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO customer_contacts (customer_id, updated_at, demo) VALUES (?, now(),"
                        + " TRUE)",
                customerId);
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "2600.00", T1);
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "2600.00", T1.plusSeconds(3600));
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "2600.00", T1.plusSeconds(7200));
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "2600.00", T1.plusSeconds(10800));

        awaitTrue(() -> countAlerts(customerId, "CUMULATIVE_AMOUNT") == 1);
        // Quatre opérations seulement : RAPID_SUCCESSION ne doit pas se déclencher
        assertThat(countAlerts(customerId, "RAPID_SUCCESSION")).isZero();
        var alert =
                jdbc.queryForMap(
                        "SELECT severity, description, demo FROM fraud_alerts WHERE customer_id = ?"
                                + " AND rule_code = 'CUMULATIVE_AMOUNT'",
                        customerId);
        assertThat(alert.get("severity")).isEqualTo("HIGH");
        assertThat((Boolean) alert.get("demo")).isTrue();

        // L'événement FraudAlertDetected part dans l'outbox, clé = customerId
        awaitTrue(() -> countOutboxFraudAlerts(customerId) == 1);
        var row =
                jdbc.queryForMap(
                        "SELECT topic, payload::text AS payload FROM outbox_events"
                                + " WHERE event_type = 'FraudAlertDetected' AND message_key = ?",
                        customerId.toString());
        assertThat(row.get("topic")).isEqualTo("bank.fraud-alerts");
        assertThat((String) row.get("payload"))
                .contains("\"ruleCode\": \"CUMULATIVE_AMOUNT\"")
                .contains("\"severity\": \"HIGH\"")
                .contains(customerId.toString());
    }

    @Test
    void leMemeEventIdRejeteNeDupliqueNiLOperationNiLAlerte() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        var last = UUID.randomUUID();
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1);
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(20));
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(40));
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(60));
        var replayed = withdrawalMessage(last, accountId, customerId, "10.00", T1.plusSeconds(80));
        send("bank.transactions", accountId.toString(), replayed);
        send("bank.transactions", accountId.toString(), replayed);

        awaitTrue(() -> countAlerts(customerId, "RAPID_SUCCESSION") == 1);
        assertThat(countAlerts(customerId, "RAPID_SUCCESSION")).isEqualTo(1);
    }

    @Test
    void uneAlerteExistanteAMoinsDUneFenetreNEstPasDoublee() {
        var customerId = UUID.randomUUID();
        // Alerte de la 0.4.0 : identifiant aléatoire
        recorder.record(createDetection(customerId, T1));
        jdbc.update(
                "UPDATE fraud_alerts SET id = ? WHERE customer_id = ?",
                UUID.randomUUID(),
                customerId);

        recorder.record(createDetection(customerId, T1.plusSeconds(3600)));

        assertThat(countAlerts(customerId, "CUMULATIVE_AMOUNT")).isEqualTo(1);
        assertThat(countOutboxFraudAlerts(customerId)).isEqualTo(1);

        recorder.record(createDetection(customerId, T1.plus(Duration.ofHours(25))));
        assertThat(countAlerts(customerId, "CUMULATIVE_AMOUNT")).isEqualTo(2);
    }

    private static FraudDetection createDetection(UUID customerId, Instant detectedAt) {
        return new FraudDetection(
                customerId,
                "CUMULATIVE_AMOUNT",
                "HIGH",
                "Cumul supérieur au plafond",
                detectedAt,
                Duration.ofHours(24));
    }

    private int countAlerts(UUID customerId, String ruleCode) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM fraud_alerts WHERE customer_id = ?"
                                + " AND rule_code = ?",
                        Long.class,
                        customerId,
                        ruleCode);
        return count != null ? count.intValue() : 0;
    }

    private int countOutboxFraudAlerts(UUID customerId) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE event_type ="
                                + " 'FraudAlertDetected' AND message_key = ?",
                        Long.class,
                        customerId.toString());
        return count != null ? count.intValue() : 0;
    }

    private void sendDeposit(
            UUID eventId, UUID accountId, UUID customerId, String amount, Instant occurredAt)
            throws Exception {
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(eventId, accountId, customerId, amount, occurredAt));
    }

    private void sendWithdrawal(
            UUID eventId, UUID accountId, UUID customerId, String amount, Instant occurredAt)
            throws Exception {
        send(
                "bank.transactions",
                accountId.toString(),
                withdrawalMessage(eventId, accountId, customerId, amount, occurredAt));
    }

    private void sendTransferOut(
            UUID eventId, UUID accountId, UUID customerId, String amount, Instant occurredAt)
            throws Exception {
        send(
                "bank.transfers",
                accountId.toString(),
                transferMessage(
                        eventId,
                        accountId,
                        customerId,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        amount,
                        occurredAt));
    }

    private static String depositMessage(
            UUID eventId, UUID accountId, UUID customerId, String amount, Instant occurredAt) {
        return bankingMessage(
                eventId, "DepositCompleted", accountId, customerId, amount, occurredAt);
    }

    private static String withdrawalMessage(
            UUID eventId, UUID accountId, UUID customerId, String amount, Instant occurredAt) {
        return bankingMessage(
                eventId, "WithdrawalCompleted", accountId, customerId, amount, occurredAt);
    }

    private static String bankingMessage(
            UUID eventId,
            String type,
            UUID accountId,
            UUID customerId,
            String amount,
            Instant occurredAt) {
        return """
        {"eventId":"%s","eventType":"%s","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transactionId":"%s","accountId":"%s","customerId":"%s","amount":"%s",\
        "currency":"EUR","balanceAfter":"120.00","performedByRole":"CLIENT"}}\
        """
                .formatted(
                        eventId,
                        type,
                        occurredAt,
                        UUID.randomUUID(),
                        accountId,
                        customerId,
                        amount);
    }

    private static String transferMessage(
            UUID eventId,
            UUID sourceAccountId,
            UUID sourceCustomerId,
            UUID destinationAccountId,
            UUID destinationCustomerId,
            String amount,
            Instant occurredAt) {
        return """
        {"eventId":"%s","eventType":"TransferCompleted","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"%s",\
        "currency":"EUR","performedByRole":"CLIENT"}}\
        """
                .formatted(
                        eventId,
                        occurredAt,
                        UUID.randomUUID(),
                        sourceAccountId,
                        sourceCustomerId,
                        destinationAccountId,
                        destinationCustomerId,
                        amount);
    }
}
