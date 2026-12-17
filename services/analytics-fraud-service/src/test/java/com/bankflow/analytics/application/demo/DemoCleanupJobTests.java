package com.bankflow.analytics.application.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsTestSupport;
import java.sql.Timestamp;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Nettoyage nocturne de la démonstration (BF-021-09) : les revues OPEN de démonstration sont
 * refusées avec le motif du nettoyage, les autres ne bougent pas, et la décision part dans l'outbox
 * comme un refus d'administrateur.
 */
class DemoCleanupJobTests extends AnalyticsTestSupport {

    private static final UUID SYSTEM_ID = new UUID(0, 0);
    private static final String CLEANUP_REASON = "Nettoyage de la démonstration";

    @Autowired private DemoCleanupJob cleanupJob;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void cleanTables() {
        jdbc.update("DELETE FROM outbox_events");
        jdbc.update("DELETE FROM transfer_reviews");
        jdbc.update("DELETE FROM fraud_alerts");
    }

    @Test
    void leNettoyageRefuseLesRevuesDeDemonstrationOuvertes() {
        var demoOpen = insertReview("OPEN", true, false);
        var notDemo = insertReview("OPEN", false, false);
        var alreadyDecided = insertReview("APPROVED", true, true);

        cleanupJob.cleanup();

        var cleaned =
                jdbc.queryForMap(
                        "SELECT status, reason, decided_by::text AS decided_by FROM"
                                + " transfer_reviews WHERE id = ?",
                        demoOpen);
        assertThat(cleaned.get("status")).isEqualTo("REJECTED");
        assertThat(cleaned.get("reason")).isEqualTo(CLEANUP_REASON);
        assertThat(cleaned.get("decided_by")).isEqualTo(SYSTEM_ID.toString());

        var untouched =
                jdbc.queryForObject(
                        "SELECT status FROM transfer_reviews WHERE id = ?", String.class, notDemo);
        assertThat(untouched).isEqualTo("OPEN");

        var decided =
                jdbc.queryForMap(
                        "SELECT status, reason, decided_by::text AS decided_by FROM"
                                + " transfer_reviews WHERE id = ?",
                        alreadyDecided);
        assertThat(decided.get("status")).isEqualTo("APPROVED");
        assertThat(decided.get("reason")).isEqualTo("Motif initial");
        assertThat(decided.get("decided_by")).isNotEqualTo(SYSTEM_ID.toString());

        // La décision du nettoyage part dans l'outbox, comme un refus d'administrateur
        var decision =
                jdbc.queryForObject(
                        "SELECT payload::text FROM outbox_events WHERE event_type ="
                                + " 'TransferReviewDecided' AND aggregate_id = ?",
                        String.class,
                        demoOpen);
        assertThat(decision).contains("\"decision\": \"REJECTED\"").contains(CLEANUP_REASON);
        var decidedCount =
                jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE event_type ="
                                + " 'TransferReviewDecided' AND aggregate_id = ?",
                        Long.class,
                        alreadyDecided);
        assertThat(decidedCount).isZero();
    }

    @Test
    void leNettoyageEstIdempotent() {
        var demoOpen = insertReview("OPEN", true, false);

        cleanupJob.cleanup();
        cleanupJob.cleanup();

        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE event_type ="
                                + " 'TransferReviewDecided' AND aggregate_id = ?",
                        Long.class,
                        demoOpen);
        assertThat(count).isEqualTo(1);
    }

    private UUID insertReview(String status, boolean demo, boolean decided) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO transfer_reviews (id, transfer_id, source_account_id,"
                        + " source_customer_id, destination_account_id, destination_customer_id,"
                        + " amount, currency, demo, status, reason, requested_at, decided_at,"
                        + " decided_by)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 6000.00, 'EUR', ?, ?, ?, ?, ?, ?)",
                id,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                demo,
                status,
                decided ? "Motif initial" : null,
                Timestamp.from(T1),
                decided ? Timestamp.from(T1.plusSeconds(3600)) : null,
                decided ? UUID.randomUUID() : null);
        return id;
    }
}
