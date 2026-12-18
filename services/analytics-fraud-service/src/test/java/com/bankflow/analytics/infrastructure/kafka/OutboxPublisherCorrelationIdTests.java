package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;

class OutboxPublisherCorrelationIdTests {

    private static final UUID EVENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Test
    void lIdConserveEstPrioritaireSurLeMdc() throws Exception {
        var header =
                uniqueEnTete(
                        OutboxPublisher.buildCorrelationHeaders(
                                "corr-du-mdc", "corr-stocke", EVENT_ID));
        assertThat(header).isEqualTo("corr-stocke");
    }

    @Test
    void sansMdcLEnTetePorteLeCorrelationIdConserveALecriture() throws Exception {
        var header =
                uniqueEnTete(
                        OutboxPublisher.buildCorrelationHeaders(null, "corr-stocke", EVENT_ID));
        assertThat(header).isEqualTo("corr-stocke");
    }

    @Test
    void sansAucuneTraceLEnTetePorteLIdentifiantDeLEvenement() throws Exception {
        var header = uniqueEnTete(OutboxPublisher.buildCorrelationHeaders(null, null, EVENT_ID));
        assertThat(header).isEqualTo(EVENT_ID.toString());
    }

    private static String uniqueEnTete(Iterable<Header> headers) {
        var values = new java.util.ArrayList<String>();
        for (Header header : headers) {
            assertThat(header.key()).isEqualTo("correlationId");
            values.add(new String(header.value(), java.nio.charset.StandardCharsets.UTF_8));
        }
        assertThat(values).hasSize(1);
        return values.getFirst();
    }
}
