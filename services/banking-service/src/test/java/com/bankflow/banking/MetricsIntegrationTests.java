package com.bankflow.banking;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.application.transfer.TransferDecision;
import com.bankflow.banking.application.transfer.TransferDecisionService;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;

/**
 * Le point Prometheus est public et expose les métriques métier à noms figés, consommées par les
 * dashboards. Les jauges outbox sont évaluées au scrape : la base est disponible dans les tests.
 */
@AutoConfigureMetrics
class MetricsIntegrationTests extends BankingApiTestSupport {

    @Autowired private TransferDecisionService transferDecisions;

    @Test
    void prometheusEstPublicEtExposeLesMetriquesJvm() throws Exception {
        var response = send("GET", "/actuator/prometheus", null, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("jvm_");
    }

    @Test
    void leLagDesGroupesDeConsommateursEstExpose() throws Exception {
        assertThat(prometheus()).contains("kafka_consumer_fetch_manager_records_lag");
    }

    @Test
    void lesJaugesDeLoutboxSontExposees() throws Exception {
        var body = prometheus();

        assertThat(body).contains("bankflow_outbox_pending");
        assertThat(body).contains("bankflow_outbox_failed");
    }

    @Test
    void unVirementExecuteEstCompteCompleted() throws Exception {
        var source = createHolder("EUR", "100.00");
        var destination = createHolder("EUR", "0.00");

        var response = transfer(source, source.accountId(), destination.iban(), "10.00");

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(prometheus()).contains("bankflow_transfers_total{outcome=\"completed\"}");
    }

    @Test
    void unVirementAuDessusDuSeuilEstComptePendingReview() throws Exception {
        var source = createHolder("EUR", "6000.00");
        var destination = createHolder("EUR", "0.00");

        var response = transfer(source, source.accountId(), destination.iban(), "5000.01");

        // Un virement en revue est accepté (202), pas créé (201)
        assertThat(response.statusCode()).isEqualTo(202);
        assertThat(prometheus()).contains("bankflow_transfers_total{outcome=\"pending_review\"}");
    }

    @Test
    void unVirementRefuseParUnConseillerEstCompteRejected() throws Exception {
        var source = createHolder("EUR", "6000.00");
        var destination = createHolder("EUR", "0.00");
        var created =
                parseJson(transfer(source, source.accountId(), destination.iban(), "5000.02"));
        var transferId = UUID.fromString(created.get("id").asString());

        transferDecisions.decide(UUID.randomUUID(), transferId, TransferDecision.REJECTED, null);

        assertThat(prometheus()).contains("bankflow_transfers_total{outcome=\"rejected\"}");
    }

    @Test
    void leMontantDuVirementExecuteEstExpose() throws Exception {
        var source = createHolder("EUR", "100.00");
        var destination = createHolder("EUR", "0.00");

        var response = transfer(source, source.accountId(), destination.iban(), "10.00");

        assertThat(response.statusCode()).isEqualTo(201);
        var body = prometheus();
        assertThat(body).contains("bankflow_transfers_amount_count{currency=\"EUR\"}");
        assertThat(body).contains("bankflow_transfers_amount_sum{currency=\"EUR\"");
    }

    @Test
    void unRefusALaCreationEstCompteAvecSaRaison() throws Exception {
        var source = createHolder("EUR", "100.00");
        var destination = createHolder("EUR", "0.00");

        var response = transfer(source, source.accountId(), destination.iban(), "200.00");

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(prometheus())
                .contains("bankflow_transfers_rejected_total{reason=\"INSUFFICIENT_FUNDS\"}");
    }

    @Test
    void unRefusPourDestinationInconnueEstCompteAvecSaRaison() throws Exception {
        var source = createHolder("EUR", "100.00");
        var iban = "FR7630006000011234567890189";

        var response = transfer(source, source.accountId(), iban, "10.00");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(prometheus())
                .contains(
                        "bankflow_transfers_rejected_total{reason=\"DESTINATION_ACCOUNT_NOT_FOUND\"}");
    }

    private record Holder(String token, String accountId, String iban) {}

    private Holder createHolder(String currency, String deposit) throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var account =
                parseJson(send("POST", "/accounts", token, "{\"currency\":\"" + currency + "\"}"));
        var accountId = account.get("id").asString();
        send(
                "POST",
                "/accounts/" + accountId + "/deposits",
                token,
                "{\"amount\":\"" + deposit + "\"}");
        return new Holder(token, accountId, account.get("accountNumber").asString());
    }

    private HttpResponse<String> transfer(Holder from, String sourceId, String iban, String amount)
            throws Exception {
        var body =
                "{\"sourceAccountId\":\""
                        + sourceId
                        + "\",\"destinationIban\":\""
                        + iban
                        + "\",\"amount\":\""
                        + amount
                        + "\"}";
        return send(
                "POST",
                "/transfers",
                from.token(),
                body,
                Map.of("Idempotency-Key", UUID.randomUUID().toString()));
    }

    private String prometheus() throws Exception {
        var response = send("GET", "/actuator/prometheus", null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }
}
