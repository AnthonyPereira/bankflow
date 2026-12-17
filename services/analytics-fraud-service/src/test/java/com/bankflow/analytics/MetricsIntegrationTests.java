package com.bankflow.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.application.fraud.FraudRuleEngine;
import com.bankflow.analytics.application.fraud.TransferReviewService;
import com.bankflow.analytics.application.fraud.model.CustomerOperation;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Le point Prometheus est public et expose les compteurs de fraude à noms figés, consommés par les
 * dashboards. Chaque alerte créée incrémente {@code bankflow.fraud.alerts} avec sa règle en tag.
 */
@AutoConfigureMetrics
class MetricsIntegrationTests extends AnalyticsApiTestSupport {

    @Autowired private FraudRuleEngine ruleEngine;
    @Autowired private TransferReviewService transferReviews;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void prometheusEstPublicEtExposeLesMetriquesJvm() throws Exception {
        var response = call("GET", "/actuator/prometheus", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("jvm_");
        assertThat(response.body()).contains("kafka_consumer_fetch_manager_records_lag");
        assertThat(response.body()).contains("bankflow_outbox_pending");
        assertThat(response.body()).contains("bankflow_outbox_failed");
    }

    @Test
    void uneAlerteHighAmountEstCompteeAvecSaRegle() throws Exception {
        var requested =
                new TransferReviewService.TransferReviewRequested(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        new BigDecimal("5000.01"),
                        "EUR",
                        false,
                        Instant.now());

        transferReviews.recordRequested(requested);

        assertThat(prometheus()).contains("bankflow_fraud_alerts_total{rule=\"HIGH_AMOUNT\"}");
    }

    @Test
    void uneAlerteCumulativeAmountEstCompteeAvecSaRegle() throws Exception {
        var customerId = UUID.randomUUID();

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status ->
                        ruleEngine.evaluate(
                                List.of(
                                        new CustomerOperation(
                                                UUID.randomUUID(),
                                                customerId,
                                                "WITHDRAWAL",
                                                new BigDecimal("10000.01"),
                                                "EUR",
                                                Instant.now()))));

        assertThat(prometheus())
                .contains("bankflow_fraud_alerts_total{rule=\"CUMULATIVE_AMOUNT\"}");
    }

    private String prometheus() throws Exception {
        var response = call("GET", "/actuator/prometheus", null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }
}
