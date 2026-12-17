package com.bankflow.analytics.api.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsApiTestSupport;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * API des alertes de fraude (BF-015-08) : réservée aux administrateurs, filtrée pour {@code
 * demo.admin}, page du plus récent au plus ancien, changement de statut.
 */
class FraudAlertApiIntegrationTests extends AnalyticsApiTestSupport {

    private static final Instant CREATED = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void cleanTables() {
        jdbc.update("DELETE FROM outbox_events");
        jdbc.update("DELETE FROM transfer_reviews");
        jdbc.update("DELETE FROM fraud_alerts");
    }

    @Test
    void unClientNeVoitPasLesAlertes() throws Exception {
        var token = clientToken(UUID.randomUUID());
        assertThat(call("GET", "/analytics/fraud-alerts", token).statusCode()).isEqualTo(403);
        assertThat(
                        patch(
                                        "/analytics/fraud-alerts/" + UUID.randomUUID(),
                                        token,
                                        "{\"status\":\"REVIEWED\"}")
                                .statusCode())
                .isEqualTo(403);
    }

    @Test
    void unAdminVoitLesAlertesDeLaPlusRecenteALaPlusAncienne() throws Exception {
        insertAlert("RAPID_SUCCESSION", "MEDIUM", "OPEN", false, CREATED);
        var newest =
                insertAlert("CUMULATIVE_AMOUNT", "HIGH", "OPEN", false, CREATED.plusSeconds(60));
        insertAlert("HIGH_AMOUNT", "HIGH", "REVIEWED", false, CREATED.minusSeconds(60));

        var response = call("GET", "/analytics/fraud-alerts", adminToken(UUID.randomUUID()));
        assertThat(response.statusCode()).isEqualTo(200);
        var body = json(response);
        assertThat(body.get("totalElements").asLong()).isEqualTo(3);
        assertThat(body.get("page").asInt()).isZero();
        var items = body.get("items");
        assertThat(items).hasSize(3);
        assertThat(items.get(0).get("id").asString()).isEqualTo(newest.toString());
        assertThat(items.get(0).get("ruleCode").asString()).isEqualTo("CUMULATIVE_AMOUNT");
        assertThat(items.get(0).get("severity").asString()).isEqualTo("HIGH");
        assertThat(items.get(0).get("status").asString()).isEqualTo("OPEN");
        assertThat(items.get(0).get("customerId").asString()).isNotEmpty();
        assertThat(items.get(0).get("transferId").isNull()).isTrue();
        assertThat(items.get(0).get("demo").asBoolean()).isFalse();
        assertThat(items.get(0).get("createdAt").asString())
                .isEqualTo(CREATED.plusSeconds(60).toString());
    }

    @Test
    void lesFiltresStatusEtRuleCodeSontAppliques() throws Exception {
        insertAlert("RAPID_SUCCESSION", "MEDIUM", "OPEN", false, CREATED);
        insertAlert("CUMULATIVE_AMOUNT", "HIGH", "REVIEWED", false, CREATED);

        var admin = adminToken(UUID.randomUUID());
        var byStatus = json(call("GET", "/analytics/fraud-alerts?status=REVIEWED", admin));
        assertThat(byStatus.get("totalElements").asLong()).isEqualTo(1);
        assertThat(byStatus.get("items").get(0).get("ruleCode").asString())
                .isEqualTo("CUMULATIVE_AMOUNT");

        var byRule = json(call("GET", "/analytics/fraud-alerts?ruleCode=RAPID_SUCCESSION", admin));
        assertThat(byRule.get("totalElements").asLong()).isEqualTo(1);
        assertThat(byRule.get("items").get(0).get("ruleCode").asString())
                .isEqualTo("RAPID_SUCCESSION");

        var none = json(call("GET", "/analytics/fraud-alerts?ruleCode=HIGH_AMOUNT", admin));
        assertThat(none.get("totalElements").asLong()).isZero();
        assertThat(none.get("items")).isEmpty();
    }

    @Test
    void unAdminDemoNeVoitQueLesAlertesDeDemonstration() throws Exception {
        insertAlert("HIGH_AMOUNT", "HIGH", "OPEN", true, CREATED);
        insertAlert("RAPID_SUCCESSION", "MEDIUM", "OPEN", false, CREATED);

        var demoAdmin = demoAdminToken(UUID.randomUUID());
        var list = json(call("GET", "/analytics/fraud-alerts", demoAdmin));
        assertThat(list.get("totalElements").asLong()).isEqualTo(1);
        assertThat(list.get("items").get(0).get("demo").asBoolean()).isTrue();

        var notDemo = insertAlert("HIGH_AMOUNT", "HIGH", "OPEN", false, CREATED);
        assertThat(
                        patch(
                                        "/analytics/fraud-alerts/" + notDemo,
                                        demoAdmin,
                                        "{\"status\":\"REVIEWED\"}")
                                .statusCode())
                .isEqualTo(404);
    }

    @Test
    void leChangementDeStatutEstPrisEnCompte() throws Exception {
        var alert = insertAlert("CUMULATIVE_AMOUNT", "HIGH", "OPEN", false, CREATED);
        var admin = adminToken(UUID.randomUUID());

        var reviewed =
                patch("/analytics/fraud-alerts/" + alert, admin, "{\"status\":\"REVIEWED\"}");
        assertThat(reviewed.statusCode()).isEqualTo(200);
        assertThat(json(reviewed).get("status").asString()).isEqualTo("REVIEWED");

        var reopened = patch("/analytics/fraud-alerts/" + alert, admin, "{\"status\":\"OPEN\"}");
        assertThat(reopened.statusCode()).isEqualTo(200);
        assertThat(json(reopened).get("status").asString()).isEqualTo("OPEN");

        var dismissed =
                patch("/analytics/fraud-alerts/" + alert, admin, "{\"status\":\"DISMISSED\"}");
        assertThat(dismissed.statusCode()).isEqualTo(200);
        assertThat(json(dismissed).get("status").asString()).isEqualTo("DISMISSED");
    }

    @Test
    void unStatutInconnuOuUneAlerteInconnueSontRefuses() throws Exception {
        var alert = insertAlert("RAPID_SUCCESSION", "MEDIUM", "OPEN", false, CREATED);
        var admin = adminToken(UUID.randomUUID());

        var invalid = patch("/analytics/fraud-alerts/" + alert, admin, "{\"status\":\"CLOSED\"}");
        assertThat(invalid.statusCode()).isEqualTo(400);

        var absent = patch("/analytics/fraud-alerts/" + alert, admin, "{}");
        assertThat(absent.statusCode()).isEqualTo(400);

        var missing =
                patch(
                        "/analytics/fraud-alerts/" + UUID.randomUUID(),
                        admin,
                        "{\"status\":\"REVIEWED\"}");
        assertThat(missing.statusCode()).isEqualTo(404);
    }

    private UUID insertAlert(
            String ruleCode, String severity, String status, boolean demo, Instant createdAt) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fraud_alerts (id, transfer_id, customer_id, rule_code, severity,"
                        + " description, status, demo, created_at)"
                        + " VALUES (?, NULL, ?, ?, ?, ?, ?, ?, ?)",
                id,
                UUID.randomUUID(),
                ruleCode,
                severity,
                "Description de l'alerte de test.",
                status,
                demo,
                Timestamp.from(createdAt));
        return id;
    }

    private HttpResponse<String> patch(String path, String token, String body) throws Exception {
        var request =
                HttpRequest.newBuilder(uri(path))
                        .header("Authorization", "Bearer " + token)
                        .header("Content-Type", "application/json")
                        .method(
                                "PATCH",
                                HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
