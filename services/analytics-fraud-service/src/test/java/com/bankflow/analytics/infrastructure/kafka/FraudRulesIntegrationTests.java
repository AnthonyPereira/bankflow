package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsTestSupport;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Règles de fraude fenêtrées (BF-015) : les opérations consommées alimentent l'historique par
 * client, une alerte naît au plus une fois par règle et par fenêtre, l'événement {@code
 * FraudAlertDetected} part dans l'outbox, un rejeu ne duplique rien.
 */
class FraudRulesIntegrationTests extends AnalyticsTestSupport {

    @Test
    void cinqOperationsEnDeuxMinutesDeclenchentUneSeuleAlerteRapidSuccession() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1);
        sendDeposit(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(30));
        sendTransferOut(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(60));
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(90));
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(120));

        awaitTrue(() -> countOperations(customerId) == 5);
        awaitTrue(() -> countAlerts(customerId, "RAPID_SUCCESSION") == 1);
        var alert =
                jdbc.queryForMap(
                        "SELECT severity, status, demo, description FROM fraud_alerts"
                                + " WHERE customer_id = ? AND rule_code = 'RAPID_SUCCESSION'",
                        customerId);
        assertThat(alert.get("severity")).isEqualTo("MEDIUM");
        assertThat(alert.get("status")).isEqualTo("OPEN");
        assertThat((Boolean) alert.get("demo")).isFalse();

        // Une sixième opération dans la fenêtre de la première alerte : aucune nouvelle alerte
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(200));
        awaitTrue(() -> countOperations(customerId) == 6);
        assertThat(countAlerts(customerId, "RAPID_SUCCESSION")).isEqualTo(1);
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
    void leMemeEventIdRejeteNeDupliqueNiOperationNiAlerte() throws Exception {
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

        awaitTrue(() -> countOperations(customerId) == 5);
        assertThat(countAlerts(customerId, "RAPID_SUCCESSION")).isEqualTo(1);
    }

    @Test
    void unDepotEstEnregistreCommeOperationSansAlerte() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        sendDeposit(UUID.randomUUID(), accountId, customerId, "1000.00", T1);

        awaitTrue(() -> countOperations(customerId) == 1);
        var kind =
                jdbc.queryForObject(
                        "SELECT kind FROM customer_operations WHERE customer_id = ?",
                        String.class,
                        customerId);
        assertThat(kind).isEqualTo("DEPOSIT");
        assertThat(countAlerts(customerId, "RAPID_SUCCESSION")).isZero();
        assertThat(countAlerts(customerId, "CUMULATIVE_AMOUNT")).isZero();
    }

    @Test
    void desOperationsPosterieuresEnregistreesNeDeclenchentAucuneAlertePourUneOperationAncienne()
            throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        // Cinq retraits espacés d'une heure : aucune alerte entre eux
        for (var i = 0; i < 5; i++) {
            sendWithdrawal(
                    UUID.randomUUID(), accountId, customerId, "10.00", T1.plusSeconds(3600L * i));
        }
        awaitTrue(() -> countOperations(customerId) == 5);

        // Une opération ancienne arrive après coup : son historique s'arrête à occurredAt
        sendWithdrawal(UUID.randomUUID(), accountId, customerId, "10.00", T1);
        awaitTrue(() -> countOperations(customerId) == 6);

        assertThat(countAlerts(customerId, "RAPID_SUCCESSION")).isZero();
        assertThat(countAlerts(customerId, "CUMULATIVE_AMOUNT")).isZero();
    }

    private int countOperations(UUID customerId) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM customer_operations WHERE customer_id = ?",
                        Long.class,
                        customerId);
        return count != null ? count.intValue() : 0;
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
        return """
        {"eventId":"%s","eventType":"DepositCompleted","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transactionId":"%s","accountId":"%s","customerId":"%s","amount":"%s",\
        "currency":"EUR","balanceAfter":"650.00","performedByRole":"CLIENT"}}\
        """
                .formatted(eventId, occurredAt, UUID.randomUUID(), accountId, customerId, amount);
    }

    private static String withdrawalMessage(
            UUID eventId, UUID accountId, UUID customerId, String amount, Instant occurredAt) {
        return """
        {"eventId":"%s","eventType":"WithdrawalCompleted","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transactionId":"%s","accountId":"%s","customerId":"%s","amount":"%s",\
        "currency":"EUR","balanceAfter":"120.00","performedByRole":"CLIENT"}}\
        """
                .formatted(eventId, occurredAt, UUID.randomUUID(), accountId, customerId, amount);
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
