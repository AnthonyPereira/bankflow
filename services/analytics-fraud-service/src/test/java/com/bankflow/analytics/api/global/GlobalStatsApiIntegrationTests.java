package com.bankflow.analytics.api.global;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsApiTestSupport;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Vue d'ensemble du tableau de bord (BF-014-08) : réservée aux administrateurs, fenêtre bornée à
 * 365 jours, un virement compté une seule fois et isolation des données de démonstration.
 */
class GlobalStatsApiIntegrationTests extends AnalyticsApiTestSupport {

    private static final Instant UPDATED = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void cleanTables() {
        jdbc.update("DELETE FROM daily_statistics");
        jdbc.update("DELETE FROM fraud_alerts");
        jdbc.update("DELETE FROM transfer_reviews");
        jdbc.update("DELETE FROM customer_contacts");
    }

    @Test
    void uneRouteSansJwtOuPourUnClientEstRefusee() throws Exception {
        assertThat(call("GET", "/analytics/global", null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/analytics/global", clientToken(UUID.randomUUID())).statusCode())
                .isEqualTo(403);
    }

    @Test
    void laVueDensembleAgreggeLesCompteursEtLesVolumesParDevise() throws Exception {
        var customerId = UUID.randomUUID();
        insertContact(customerId, UPDATED, false);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-15"), "DEPOSIT", "150.00", 1);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-15"), "WITHDRAWAL", "30.00", 1);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-16"), "TRANSFER_OUT", "20.50", 1);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-16"), "TRANSFER_IN", "20.50", 1);
        insertAlert("OPEN", false);
        insertAlert("REVIEWED", false);
        insertReview("OPEN", false);

        var response = call("GET", "/analytics/global?days=30", adminToken(UUID.randomUUID()));

        assertThat(response.statusCode()).isEqualTo(200);
        var body = json(response);
        assertThat(body.get("customers").asLong()).isEqualTo(1);
        assertThat(body.get("openAlerts").asLong()).isEqualTo(1);
        assertThat(body.get("pendingReviews").asLong()).isEqualTo(1);
        var volumes = body.get("volumes");
        assertThat(volumes).hasSize(1);
        var volume = volumes.get(0);
        assertThat(volume.get("currency").asString()).isEqualTo("EUR");
        assertThat(volume.get("deposits").asString()).isEqualTo("150.00");
        assertThat(volume.get("withdrawals").asString()).isEqualTo("30.00");
        // Un virement n'est compté qu'une seule fois : le TRANSFER_IN est ignoré
        assertThat(volume.get("transfers").asString()).isEqualTo("20.50");
        assertThat(volume.get("operations").asLong()).isEqualTo(3);
    }

    @Test
    void lesTotauxJournaliersRegroupentParJourEtDevise() throws Exception {
        var customerId = UUID.randomUUID();
        insertContact(customerId, UPDATED, false);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-15"), "DEPOSIT", "150.00", 1);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-15"), "WITHDRAWAL", "30.00", 1);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-16"), "TRANSFER_OUT", "20.50", 1);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-16"), "TRANSFER_IN", "20.50", 1);

        var body = json(call("GET", "/analytics/global?days=30", adminToken(UUID.randomUUID())));

        var daily = body.get("daily");
        assertThat(daily).hasSize(2);
        assertThat(daily.get(0).get("day").asString()).isEqualTo("2026-12-15");
        assertThat(daily.get(0).get("currency").asString()).isEqualTo("EUR");
        assertThat(daily.get(0).get("operations").asLong()).isEqualTo(2);
        assertThat(daily.get(0).get("total").asString()).isEqualTo("180.00");
        assertThat(daily.get(1).get("day").asString()).isEqualTo("2026-12-16");
        assertThat(daily.get(1).get("operations").asLong()).isEqualTo(1);
        assertThat(daily.get(1).get("total").asString()).isEqualTo("20.50");
    }

    @Test
    void lesOperationsHorsFenetreSontExclues() throws Exception {
        var customerId = UUID.randomUUID();
        insertContact(customerId, UPDATED, false);
        insertStatisticsRow(customerId, Date.valueOf("2026-12-15"), "DEPOSIT", "150.00", 1);
        insertStatisticsRow(customerId, Date.valueOf("2026-01-01"), "DEPOSIT", "500.00", 1);

        var body = json(call("GET", "/analytics/global?days=30", adminToken(UUID.randomUUID())));

        assertThat(body.get("volumes").get(0).get("deposits").asString()).isEqualTo("150.00");
        assertThat(body.get("daily").get(0).get("total").asString()).isEqualTo("150.00");
    }

    @Test
    void unAdminDemoNeVoitQueLesDonneesDeDemonstration() throws Exception {
        var demoCustomer = UUID.randomUUID();
        var realCustomer = UUID.randomUUID();
        insertContact(demoCustomer, UPDATED, true);
        insertContact(realCustomer, UPDATED, false);
        insertStatisticsRow(demoCustomer, Date.valueOf("2026-12-15"), "DEPOSIT", "10.00", 1);
        insertStatisticsRow(realCustomer, Date.valueOf("2026-12-15"), "DEPOSIT", "500.00", 1);
        insertAlert("OPEN", true);
        insertAlert("OPEN", false);
        insertReview("OPEN", true);
        insertReview("OPEN", false);

        var body =
                json(call("GET", "/analytics/global?days=30", demoAdminToken(UUID.randomUUID())));

        assertThat(body.get("customers").asLong()).isEqualTo(1);
        assertThat(body.get("openAlerts").asLong()).isEqualTo(1);
        assertThat(body.get("pendingReviews").asLong()).isEqualTo(1);
        assertThat(body.get("volumes").get(0).get("deposits").asString()).isEqualTo("10.00");
    }

    @Test
    void uneFenetreHorsBornesEstRefusee() throws Exception {
        var admin = adminToken(UUID.randomUUID());
        var zero = call("GET", "/analytics/global?days=0", admin);
        var tooLong = call("GET", "/analytics/global?days=366", admin);

        assertThat(zero.statusCode()).isEqualTo(400);
        assertThat(json(zero).get("code").asString()).isEqualTo("INVALID_GLOBAL_WINDOW");
        assertThat(tooLong.statusCode()).isEqualTo(400);
        assertThat(call("GET", "/analytics/global?days=1", admin).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/analytics/global?days=365", admin).statusCode()).isEqualTo(200);
    }

    private void insertContact(UUID customerId, Instant updatedAt, boolean demo) {
        jdbc.update(
                "INSERT INTO customer_contacts (customer_id, user_id, updated_at, demo)"
                        + " VALUES (?, NULL, ?, ?)",
                customerId,
                Timestamp.from(updatedAt),
                demo);
    }

    private void insertStatisticsRow(
            UUID customerId, Date day, String type, String total, int operations) {
        jdbc.update(
                "INSERT INTO daily_statistics (customer_id, account_id, currency, day, type,"
                        + " internal, total, operation_count)"
                        + " VALUES (?, ?, 'EUR', ?, ?, FALSE, ?, ?)",
                customerId,
                UUID.randomUUID(),
                day,
                type,
                new BigDecimal(total),
                operations);
    }

    private void insertAlert(String status, boolean demo) {
        jdbc.update(
                "INSERT INTO fraud_alerts (id, transfer_id, customer_id, rule_code, severity,"
                        + " description, status, demo, created_at)"
                        + " VALUES (?, NULL, ?, 'HIGH_AMOUNT', 'HIGH', 'Alerte de test.', ?, ?, ?)",
                UUID.randomUUID(),
                UUID.randomUUID(),
                status,
                demo,
                Timestamp.from(UPDATED));
    }

    private void insertReview(String status, boolean demo) {
        jdbc.update(
                "INSERT INTO transfer_reviews (id, transfer_id, source_account_id,"
                        + " source_customer_id, destination_account_id, destination_customer_id,"
                        + " amount, currency, demo, status, requested_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 6000.00, 'EUR', ?, ?, ?)",
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                demo,
                status,
                Timestamp.from(UPDATED));
    }
}
