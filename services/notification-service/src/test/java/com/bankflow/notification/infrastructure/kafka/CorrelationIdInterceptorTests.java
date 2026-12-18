package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class CorrelationIdInterceptorTests {

    private final CorrelationIdInterceptor interceptor = new CorrelationIdInterceptor();

    @AfterEach
    void nettoieLeMdc() {
        MDC.remove(CorrelationIdInterceptor.MDC_KEY);
    }

    @Test
    void metLEnteteDansLeMdcPuisLeNettoieApresLeTraitement() {
        var record =
                new ConsumerRecord<Object, Object>("bank.transactions", 0, 0L, "cle", "valeur");
        record.headers()
                .add(
                        CorrelationIdInterceptor.HEADER,
                        "corr-de-la-requete".getBytes(StandardCharsets.UTF_8));

        interceptor.intercept(record, null);
        assertThat(MDC.get(CorrelationIdInterceptor.MDC_KEY)).isEqualTo("corr-de-la-requete");

        interceptor.afterRecord(record, null);
        assertThat(MDC.get(CorrelationIdInterceptor.MDC_KEY)).isNull();
    }

    @Test
    void sansEnteteLeMdcResteVide() {
        var record =
                new ConsumerRecord<Object, Object>("bank.transactions", 0, 0L, "cle", "valeur");

        interceptor.intercept(record, null);

        assertThat(MDC.get(CorrelationIdInterceptor.MDC_KEY)).isNull();
    }

    @Test
    void unEnteteVideEstIgnore() {
        var record =
                new ConsumerRecord<Object, Object>("bank.transactions", 0, 0L, "cle", "valeur");
        record.headers()
                .add(CorrelationIdInterceptor.HEADER, "  ".getBytes(StandardCharsets.UTF_8));

        interceptor.intercept(record, null);

        assertThat(MDC.get(CorrelationIdInterceptor.MDC_KEY)).isNull();
    }

    @Test
    void unEnteteInvalideEstTraiteCommeAbsent() {
        var record =
                new ConsumerRecord<Object, Object>("bank.transactions", 0, 0L, "cle", "valeur");
        record.headers()
                .add(
                        CorrelationIdInterceptor.HEADER,
                        "corr\ninjected".getBytes(StandardCharsets.UTF_8));

        interceptor.intercept(record, null);

        assertThat(MDC.get(CorrelationIdInterceptor.MDC_KEY)).isNull();
    }

    @Test
    void lEnteteDuMessageNEstPasReecrit() {
        var record =
                new ConsumerRecord<Object, Object>("bank.transactions", 0, 0L, "cle", "valeur");
        record.headers()
                .add(
                        CorrelationIdInterceptor.HEADER,
                        "corr-de-la-requete".getBytes(StandardCharsets.UTF_8));

        var intercepte = interceptor.intercept(record, null);

        assertThat(
                        new String(
                                intercepte.headers().lastHeader("correlationId").value(),
                                StandardCharsets.UTF_8))
                .isEqualTo("corr-de-la-requete");
    }
}
