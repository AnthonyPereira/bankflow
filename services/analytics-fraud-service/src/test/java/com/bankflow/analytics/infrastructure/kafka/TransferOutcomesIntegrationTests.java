package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Consommation de {@code bank.transfer-outcomes} : une revue APPROVED ou OPEN passe REJECTED avec
 * le motif de l'événement et son alerte HIGH_AMOUNT passe REVIEWED, un rejeu ne change rien, une
 * revue déjà REJECTED ne bouge pas, un type d'événement non refus est ignoré sans DLT.
 */
class TransferOutcomesIntegrationTests extends AnalyticsTestSupport {

    @Test
    void unRefusApresValidationPasseLaRevueEnRejected() throws Exception {
        var transferId = UUID.randomUUID();
        insertReview(transferId, "APPROVED");
        insertAlert(transferId);

        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(UUID.randomUUID(), transferId, "CUSTOMER_SUSPENDED", null));

        awaitTrue(() -> "REJECTED".equals(reviewStatus(transferId)));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT reason FROM transfer_reviews WHERE transfer_id = ?",
                                String.class,
                                transferId))
                .isEqualTo("Client suspendu");
        assertThat(alertStatus(transferId)).isEqualTo("REVIEWED");
    }

    @Test
    void leMotifDeLEvenementEstPrefereAuLibelleDuCode() throws Exception {
        var transferId = UUID.randomUUID();
        insertReview(transferId, "OPEN");

        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(
                        UUID.randomUUID(), transferId, "REVIEW_REJECTED", "Virement non autorisé"));

        awaitTrue(() -> "REJECTED".equals(reviewStatus(transferId)));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT reason FROM transfer_reviews WHERE transfer_id = ?",
                                String.class,
                                transferId))
                .isEqualTo("Virement non autorisé");
    }

    @Test
    void leRejeuDuMemeEventIdNechangePasLeMotif() throws Exception {
        var transferId = UUID.randomUUID();
        insertReview(transferId, "OPEN");

        var message = rejectedMessage(UUID.randomUUID(), transferId, "REVIEW_REJECTED", null);
        send("bank.transfer-outcomes", UUID.randomUUID().toString(), message);
        awaitTrue(() -> "REJECTED".equals(reviewStatus(transferId)));
        send("bank.transfer-outcomes", UUID.randomUUID().toString(), message);

        assertThat(
                        jdbc.queryForObject(
                                "SELECT reason FROM transfer_reviews WHERE transfer_id = ?",
                                String.class,
                                transferId))
                .isEqualTo("Virement refusé par le conseiller");
        assertThat(alertStatus(transferId)).isEqualTo("REVIEWED");

        // Revue inconnue : le refus est acquitté sans effet ni erreur
        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(UUID.randomUUID(), UUID.randomUUID(), "REVIEW_REJECTED", null));
        awaitTrue(() -> countProcessed() == 3);
    }

    @Test
    void unTypeNonRefusEstIgnoreSansDlt() throws Exception {
        var ignored =
                """
                {"eventId":"%s","eventType":"TransferSkipped","eventVersion":1,\
                "occurredAt":"%s","producer":"banking-service","payload":{}}\
                """
                        .formatted(UUID.randomUUID(), T1);
        send("bank.transfer-outcomes", UUID.randomUUID().toString(), ignored);

        // Un vrai refus publié derrière est quand même traité
        var transferId = UUID.randomUUID();
        insertReview(transferId, "OPEN");
        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(UUID.randomUUID(), transferId, "REVIEW_REJECTED", null));

        awaitTrue(() -> "REJECTED".equals(reviewStatus(transferId)));
        assertThat(readDlt("bank.transfer-outcomes.DLT")).isEmpty();
    }

    @Test
    void unRefusSansCodeVaEnDltEtLeSuivantEstTraite() throws Exception {
        var key = UUID.randomUUID().toString();
        var incomplete =
                """
                {"eventId":"%s","eventType":"TransferRejected","eventVersion":1,\
                "occurredAt":"%s","producer":"banking-service","payload":{\
                "transferId":"%s","reason":null}}\
                """
                        .formatted(UUID.randomUUID(), T1, UUID.randomUUID());
        send("bank.transfer-outcomes", key, incomplete);

        var transferId = UUID.randomUUID();
        insertReview(transferId, "OPEN");
        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(UUID.randomUUID(), transferId, "REVIEW_REJECTED", null));

        awaitTrue(() -> "REJECTED".equals(reviewStatus(transferId)));
        awaitTrue(() ->
                readDlt("bank.transfer-outcomes.DLT").stream()
                        .anyMatch(value -> value.contains("TransferRejected")));
    }

    private String reviewStatus(UUID transferId) {
        return jdbc.queryForObject(
                "SELECT status FROM transfer_reviews WHERE transfer_id = ?",
                String.class,
                transferId);
    }

    private String alertStatus(UUID transferId) {
        return jdbc.queryForObject(
                "SELECT status FROM fraud_alerts WHERE transfer_id = ? AND rule_code ="
                        + " 'HIGH_AMOUNT'",
                String.class,
                transferId);
    }

    private long countProcessed() {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM processed_events WHERE consumer_name = ?",
                        Long.class,
                        com.bankflow.analytics.application.fraud.TransferReviewService
                                .CONSUMER_NAME);
        return count != null ? count : 0;
    }

    private UUID insertReview(UUID transferId, String status) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO transfer_reviews (id, transfer_id, source_account_id,"
                        + " source_customer_id, destination_account_id, destination_customer_id,"
                        + " amount, currency, demo, status, requested_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 6000.00, 'EUR', FALSE, ?, ?)",
                id,
                transferId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                status,
                java.sql.Timestamp.from(T1));
        return id;
    }

    private void insertAlert(UUID transferId) {
        jdbc.update(
                "INSERT INTO fraud_alerts (id, transfer_id, customer_id, rule_code, severity,"
                        + " description, status, demo, created_at)"
                        + " VALUES (?, ?, ?, 'HIGH_AMOUNT', 'HIGH', 'Alerte de test.', 'OPEN',"
                        + " FALSE, ?)",
                UUID.randomUUID(),
                transferId,
                UUID.randomUUID(),
                java.sql.Timestamp.from(T1));
    }

    private static String rejectedMessage(
            UUID eventId, UUID transferId, String reasonCode, String reason) {
        var reasonField = reason == null ? "\"reason\":null," : "\"reason\":\"" + reason + "\",";
        return """
        {"eventId":"%s","eventType":"TransferRejected","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"6000.00",\
        "currency":"EUR","performedByRole":"CLIENT","reasonCode":"%s",%s"note":null}}\
        """
                .formatted(
                        eventId,
                        T1,
                        transferId,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        reasonCode,
                        reasonField);
    }
}
