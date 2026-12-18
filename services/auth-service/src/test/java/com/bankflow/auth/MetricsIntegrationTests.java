package com.bankflow.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;

/**
 * Le point Prometheus est public (scrapé par Prometheus sur le port du service) et expose les
 * jauges de l'outbox à noms figés. Les détails du health restent masqués.
 */
@AutoConfigureMetrics
class MetricsIntegrationTests extends AuthApiTestSupport {

    @Test
    void prometheusEstPublicEtExposeLesMetriquesMetier() throws Exception {
        var response = send(buildRequest("/actuator/prometheus"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("jvm_");
        assertThat(response.body()).contains("kafka_consumer_fetch_manager_records_lag");
        assertThat(response.body()).contains("bankflow_outbox_pending");
        assertThat(response.body()).contains("bankflow_outbox_failed");
    }

    @Test
    void leHealthNeDivulgueAucunDetail() throws Exception {
        var response = send(buildRequest("/actuator/health"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).doesNotContain("details");
    }

    @Test
    void leStatutDeKafkaEstConsultableSansDetail() throws Exception {
        var response = send(buildRequest("/actuator/health/kafka"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).doesNotContain("details");
    }
}
