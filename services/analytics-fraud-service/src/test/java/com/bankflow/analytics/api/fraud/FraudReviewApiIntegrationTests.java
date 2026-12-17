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
 * API des revues de fraude : réservée aux administrateurs, filtrée pour {@code demo.admin},
 * décision atomique avec événement dans l'outbox.
 */
class FraudReviewApiIntegrationTests extends AnalyticsApiTestSupport {

    private static final Instant REQUESTED = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void cleanTables() {
        jdbc.update("DELETE FROM outbox_events");
        jdbc.update("DELETE FROM transfer_reviews");
        jdbc.update("DELETE FROM fraud_alerts");
    }

    @Test
    void unClientNeVoitPasLesRevues() throws Exception {
        assertThat(
                        call("GET", "/analytics/fraud-reviews", clientToken(UUID.randomUUID()))
                                .statusCode())
                .isEqualTo(403);
    }

    @Test
    void unAdminVoitLesRevuesOuvertesDeLaPlusAncienneALaPlusRecente() throws Exception {
        var admin = UUID.randomUUID();
        var first = insertReview("OPEN", false, REQUESTED);
        insertReview("OPEN", false, REQUESTED.plusSeconds(60));
        insertReview("APPROVED", false, REQUESTED);

        var response = call("GET", "/analytics/fraud-reviews?status=OPEN", adminToken(admin));
        assertThat(response.statusCode()).isEqualTo(200);
        var body = json(response);
        assertThat(body.get("totalElements").asLong()).isEqualTo(2);
        var content = body.get("content");
        assertThat(content).hasSize(2);
        assertThat(content.get(0).get("id").asString()).isEqualTo(first.toString());
        assertThat(content.get(0).get("amount").asString()).isEqualTo("6000.00");
        assertThat(content.get(0).get("currency").asString()).isEqualTo("EUR");
        assertThat(content.get(0).get("status").asString()).isEqualTo("OPEN");
        assertThat(content.get(0).get("requestedAt").asString()).isEqualTo(REQUESTED.toString());
        assertThat(content.get(0).get("decidedAt").isNull()).isTrue();
    }

    @Test
    void unAdminDemoNeVoitQueLesRevuesDeDemonstration() throws Exception {
        var demo = insertReview("OPEN", true, REQUESTED);
        insertReview("OPEN", false, REQUESTED);

        var response = call("GET", "/analytics/fraud-reviews", demoAdminToken(UUID.randomUUID()));
        assertThat(response.statusCode()).isEqualTo(200);
        var content = json(response).get("content");
        assertThat(content).hasSize(1);
        assertThat(content.get(0).get("id").asString()).isEqualTo(demo.toString());
    }

    @Test
    void laTailleDePageEstPlafonneeACent() throws Exception {
        var response =
                call("GET", "/analytics/fraud-reviews?size=500", adminToken(UUID.randomUUID()));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("size").asInt()).isEqualTo(100);
    }

    @Test
    void lAdminDecideUnVirementEtLEvenementPartDansLoutbox() throws Exception {
        var admin = UUID.randomUUID();
        var review = insertReview("OPEN", false, REQUESTED);

        var response =
                post(
                        "/analytics/fraud-reviews/" + review + "/decision",
                        adminToken(admin),
                        "{\"decision\":\"APPROVE\",\"reason\":null}");
        assertThat(response.statusCode()).isEqualTo(200);
        var body = json(response);
        assertThat(body.get("status").asString()).isEqualTo("APPROVED");
        assertThat(body.get("reason").isNull()).isTrue();
        assertThat(body.get("decidedAt").isNull()).isFalse();

        var transferId =
                jdbc.queryForObject(
                        "SELECT transfer_id FROM transfer_reviews WHERE id = ?",
                        UUID.class,
                        review);
        var sourceAccountId =
                jdbc.queryForObject(
                        "SELECT source_account_id FROM transfer_reviews WHERE id = ?",
                        UUID.class,
                        review);
        awaitTrue(() -> countOutboxRows() > 0);
        var rows =
                jdbc.query(
                        "SELECT event_type, topic, message_key, payload::text AS payload"
                                + " FROM outbox_events WHERE event_type = 'TransferReviewDecided'",
                        (rs, row) ->
                                new String[] {
                                    rs.getString("event_type"),
                                    rs.getString("topic"),
                                    rs.getString("message_key"),
                                    rs.getString("payload")
                                });
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)[0]).isEqualTo("TransferReviewDecided");
        assertThat(rows.get(0)[1]).isEqualTo("bank.transfer-decisions");
        assertThat(rows.get(0)[2]).isEqualTo(sourceAccountId.toString());
        var payload = objectMapper.readTree(rows.get(0)[3]);
        assertThat(payload.get("transferId").asString()).isEqualTo(transferId.toString());
        assertThat(payload.get("decision").asString()).isEqualTo("APPROVED");
        assertThat(payload.get("reason").isNull()).isTrue();
    }

    @Test
    void unRefusExigeUnMotif() throws Exception {
        var review = insertReview("OPEN", false, REQUESTED);

        var missing =
                post(
                        "/analytics/fraud-reviews/" + review + "/decision",
                        adminToken(UUID.randomUUID()),
                        "{\"decision\":\"REJECT\",\"reason\":\"  \"}");
        assertThat(missing.statusCode()).isEqualTo(400);

        var ok =
                post(
                        "/analytics/fraud-reviews/" + review + "/decision",
                        adminToken(UUID.randomUUID()),
                        "{\"decision\":\"REJECT\",\"reason\":\"Montant suspect\"}");
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(json(ok).get("status").asString()).isEqualTo("REJECTED");
    }

    @Test
    void uneDeuxiemeDecisionEstRefuseeEn409() throws Exception {
        var admin = UUID.randomUUID();
        var review = insertReview("OPEN", false, REQUESTED);
        var body = "{\"decision\":\"APPROVE\",\"reason\":null}";
        assertThat(
                        post(
                                        "/analytics/fraud-reviews/" + review + "/decision",
                                        adminToken(admin),
                                        body)
                                .statusCode())
                .isEqualTo(200);

        var second =
                post(
                        "/analytics/fraud-reviews/" + review + "/decision",
                        adminToken(UUID.randomUUID()),
                        "{\"decision\":\"REJECT\",\"reason\":\"Trop tard\"}");
        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(json(second).get("code").asString()).isEqualTo("REVIEW_ALREADY_DECIDED");
    }

    @Test
    void uneRevueInconnueOuNonDemoRenvoie404() throws Exception {
        var demoAdmin = demoAdminToken(UUID.randomUUID());
        assertThat(
                        post(
                                        "/analytics/fraud-reviews/"
                                                + UUID.randomUUID()
                                                + "/decision",
                                        demoAdmin,
                                        "{\"decision\":\"APPROVE\",\"reason\":null}")
                                .statusCode())
                .isEqualTo(404);
        // Une revue inconnue renvoie 404 même avec une demande valide
        assertThat(
                        post(
                                        "/analytics/fraud-reviews/"
                                                + UUID.randomUUID()
                                                + "/decision",
                                        demoAdmin,
                                        "{\"decision\":\"APPROVE\"}")
                                .statusCode())
                .isEqualTo(404);

        var notDemo = insertReview("OPEN", false, REQUESTED);
        assertThat(
                        post(
                                        "/analytics/fraud-reviews/" + notDemo + "/decision",
                                        demoAdmin,
                                        "{\"decision\":\"APPROVE\",\"reason\":null}")
                                .statusCode())
                .isEqualTo(404);
        // La liste du même admin démo n'inclut pas la revue non démo
        var list = call("GET", "/analytics/fraud-reviews", demoAdmin);
        assertThat(json(list).get("totalElements").asLong()).isZero();
    }

    @Test
    void uneDecisionInconnueEstRefusee() throws Exception {
        var review = insertReview("OPEN", false, REQUESTED);
        var response =
                post(
                        "/analytics/fraud-reviews/" + review + "/decision",
                        adminToken(UUID.randomUUID()),
                        "{\"decision\":\"MAYBE\"}");
        assertThat(response.statusCode()).isEqualTo(400);
    }

    private UUID insertReview(String status, boolean demo, Instant requestedAt) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO transfer_reviews (id, transfer_id, source_account_id,"
                        + " source_customer_id, destination_account_id, destination_customer_id,"
                        + " amount, currency, demo, status, requested_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 6000.00, 'EUR', ?, ?, ?)",
                id,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                demo,
                status,
                Timestamp.from(requestedAt));
        return id;
    }

    private long countOutboxRows() {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE event_type ="
                                + " 'TransferReviewDecided'",
                        Long.class);
        return count != null ? count : 0;
    }

    private HttpResponse<String> post(String path, String token, String body) throws Exception {
        var request =
                HttpRequest.newBuilder(uri(path))
                        .header("Authorization", "Bearer " + token)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
