package com.bankflow.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.endpoint.EndpointId;
import org.springframework.boot.actuate.endpoint.web.PathMappedEndpoints;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;

/** Seuls health et prometheus sont exposés en HTTP, sans jeton : l'info a été retirée. */
@AutoConfigureMetrics
class ActuatorExposureIntegrationTests extends AuthApiTestSupport {

    @Autowired private PathMappedEndpoints endpoints;

    @Test
    void seulsHealthEtPrometheusSontExposes() throws Exception {
        assertThat(endpoints.getPath(EndpointId.of("health"))).isNotNull();
        assertThat(endpoints.getPath(EndpointId.of("prometheus"))).isNotNull();
        assertThat(endpoints.getPath(EndpointId.of("info"))).isNull();
        assertThat(send(buildRequest("/actuator/health")).statusCode()).isEqualTo(200);
    }
}
