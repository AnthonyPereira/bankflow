package com.bankflow.analytics.api.statistics;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsApiTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Les trois routes /analytics/me/* : authentification, bornes, virements internes, isolation. */
class StatisticsApiIntegrationTests extends AnalyticsApiTestSupport {

    private static final String FROM = "from=2026-11-01";
    private static final String TO = "to=2026-12-31";

    @Test
    void uneRouteSansJwtEstRefusee() throws Exception {
        var response = call("GET", "/analytics/me/summary", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                .contains("application/problem+json");
    }

    @Test
    void unePlageInvalideEstRefuseeEnProblemDetail() throws Exception {
        var userId = UUID.randomUUID();
        var response =
                call(
                        "GET",
                        "/analytics/me/summary?from=2026-12-31&to=2026-11-01",
                        clientToken(userId));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(json(response).path("code").asString()).isEqualTo("INVALID_DATE_RANGE");
    }

    @Test
    void unePlageDePlusDe366JoursEstRefusee() throws Exception {
        var userId = UUID.randomUUID();
        var response =
                call(
                        "GET",
                        "/analytics/me/summary?from=2025-01-01&to=2026-12-31",
                        clientToken(userId));

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void unUtilisateurSansClientConnuRecoitUneReponseVide() throws Exception {
        var userId = UUID.randomUUID();
        var response = call("GET", "/analytics/me/summary?" + FROM + "&" + TO, clientToken(userId));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).path("currencies").isEmpty()).isTrue();
        assertThat(json(response).path("from").asString()).isEqualTo("2026-11-01");
    }

    @Test
    void leResumeCompteLesRevenusEtDepensesParDevise() throws Exception {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        publishCustomer(customerId, userId, T1);
        awaitTrue(() -> customerKnown(userId));
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "150.00"));
        send(
                "bank.transactions",
                accountId.toString(),
                withdrawalMessage(UUID.randomUUID(), accountId, customerId, "30.00"));
        awaitTrue(() ->
                jdbc.queryForObject(
                                "SELECT count(*) FROM daily_statistics WHERE customer_id = ?",
                                Integer.class,
                                customerId)
                        == 2);

        var response = call("GET", "/analytics/me/summary?" + FROM + "&" + TO, clientToken(userId));

        assertThat(response.statusCode()).isEqualTo(200);
        var body = json(response);
        assertThat(body.path("currencies")).hasSize(1);
        var currency = body.path("currencies").get(0);
        assertThat(currency.path("currency").asString()).isEqualTo("EUR");
        assertThat(currency.path("income").asString()).isEqualTo("150.00");
        assertThat(currency.path("expenses").asString()).isEqualTo("30.00");
        assertThat(currency.path("operationCount").asLong()).isEqualTo(2);
    }

    @Test
    void sansAccountIdLesVirementsInternesSontExclusDesRevenusEtDepenses() throws Exception {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var sourceAccount = UUID.randomUUID();
        var destinationAccount = UUID.randomUUID();
        publishCustomer(customerId, userId, T1);
        awaitTrue(() -> customerKnown(userId));
        send(
                "bank.transfers",
                sourceAccount.toString(),
                transferMessage(
                        UUID.randomUUID(),
                        sourceAccount,
                        customerId,
                        destinationAccount,
                        customerId,
                        "20.50"));
        awaitTrue(() ->
                jdbc.queryForObject(
                                "SELECT count(*) FROM daily_statistics WHERE customer_id = ?",
                                Integer.class,
                                customerId)
                        == 2);

        var response = call("GET", "/analytics/me/summary?" + FROM + "&" + TO, clientToken(userId));
        assertThat(json(response).path("currencies").isEmpty()).isTrue();

        // Avec accountId, le virement interne compte pour le compte demandé
        var withAccount =
                call(
                        "GET",
                        "/analytics/me/summary?" + FROM + "&" + TO + "&accountId=" + sourceAccount,
                        clientToken(userId));
        var currency = json(withAccount).path("currencies").get(0);
        assertThat(withAccount.statusCode()).isEqualTo(200);
        assertThat(currency.path("expenses").asString()).isEqualTo("20.50");
        assertThat(currency.path("income").asString()).isEqualTo("0.00");
    }

    @Test
    void unCompteDUnAutreClientNeDonneAucunResultat() throws Exception {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        publishCustomer(customerId, userId, T1);
        awaitTrue(() -> customerKnown(userId));
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "150.00"));
        awaitTrue(() -> countStatisticsRows(customerId) == 1);

        var response =
                call(
                        "GET",
                        "/analytics/me/summary?"
                                + FROM
                                + "&"
                                + TO
                                + "&accountId="
                                + UUID.randomUUID(),
                        clientToken(userId));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).path("currencies").isEmpty()).isTrue();
    }

    @Test
    void lesDepensesJournalieresSontTrieesEtSansJoursVides() throws Exception {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        publishCustomer(customerId, userId, T1);
        awaitTrue(() -> customerKnown(userId));
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "150.00"));
        send(
                "bank.transactions",
                accountId.toString(),
                withdrawalMessage(UUID.randomUUID(), accountId, customerId, "30.00"));
        awaitTrue(() ->
                jdbc.queryForObject(
                                "SELECT count(*) FROM daily_statistics WHERE customer_id = ?",
                                Integer.class,
                                customerId)
                        == 2);

        var response =
                call("GET", "/analytics/me/expenses?" + FROM + "&" + TO, clientToken(userId));

        assertThat(response.statusCode()).isEqualTo(200);
        var body = json(response);
        var currency = body.path("currencies").get(0);
        assertThat(currency.path("currency").asString()).isEqualTo("EUR");
        var days = currency.path("days");
        assertThat(days).hasSize(1);
        assertThat(days.get(0).path("date").asString()).isEqualTo("2026-12-01");
        assertThat(days.get(0).path("income").asString()).isEqualTo("150.00");
        assertThat(days.get(0).path("expenses").asString()).isEqualTo("30.00");
    }

    @Test
    void lesTendancesRegroupentParType() throws Exception {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        publishCustomer(customerId, userId, T1);
        awaitTrue(() -> customerKnown(userId));
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "150.00"));
        awaitTrue(() -> countStatisticsRows(customerId) == 1);

        var response = call("GET", "/analytics/me/trends?" + FROM + "&" + TO, clientToken(userId));

        assertThat(response.statusCode()).isEqualTo(200);
        var byType = json(response).path("currencies").get(0).path("byType");
        assertThat(byType).hasSize(1);
        assertThat(byType.get(0).path("type").asString()).isEqualTo("DEPOSIT");
        assertThat(byType.get(0).path("total").asString()).isEqualTo("150.00");
        assertThat(byType.get(0).path("operationCount").asLong()).isEqualTo(1);
    }

    @Test
    void unAutreUtilisateurNeVoitPasLesStatistiquesDUnAutreClient() throws Exception {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var otherUser = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        publishCustomer(customerId, userId, T1);
        awaitTrue(() -> customerKnown(userId));
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "150.00"));
        awaitTrue(() -> countStatisticsRows(customerId) == 1);

        var response =
                call("GET", "/analytics/me/summary?" + FROM + "&" + TO, clientToken(otherUser));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).path("currencies").isEmpty()).isTrue();
    }

    private boolean customerKnown(UUID userId) {
        return jdbc.queryForList(
                                "SELECT 1 FROM customer_contacts WHERE user_id = ?",
                                Integer.class,
                                userId)
                        .size()
                == 1;
    }
}
