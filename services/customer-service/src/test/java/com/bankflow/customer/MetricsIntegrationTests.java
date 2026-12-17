package com.bankflow.customer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;

/**
 * Le point Prometheus est public (scrapé par Prometheus sur le port du service) et expose les
 * jauges de l'outbox à noms figés, consommées par les dashboards.
 */
@AutoConfigureMetrics
class MetricsIntegrationTests extends CustomerApiTestSupport {

    @Test
    void prometheusEstPublicEtExposeLesMetriquesJvm() throws Exception {
        var response = get("/actuator/prometheus", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("jvm_");
        assertThat(response.body()).contains("kafka_consumer_fetch_manager_records_lag");
    }

    @Test
    void lesJaugesDeLoutboxSontExposees() throws Exception {
        var response = get("/actuator/prometheus", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("bankflow_outbox_pending");
        assertThat(response.body()).contains("bankflow_outbox_failed");
    }
}
