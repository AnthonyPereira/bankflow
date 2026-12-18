package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.infrastructure.web.CorrelationIdFilter;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.stereotype.Component;

/**
 * Replace l'en-tête Kafka {@code correlationId} produit par l'outbox dans le MDC pendant le
 * traitement du message (BF-020-08), puis le retire : les logs JSON du consommateur portent le
 * correlationId de la requête HTTP d'origine. Aucun en-tête n'est réécrit. Le générique est {@code
 * Object} : Spring Boot n'associe à son usine de conteneurs que les beans de type {@code
 * RecordInterceptor<Object, Object>}, et l'intercepteur n'utilise que les en-têtes du message.
 */
@Component
class CorrelationIdInterceptor implements RecordInterceptor<Object, Object> {

    static final String HEADER = "correlationId";
    static final String MDC_KEY = "correlationId";

    @Override
    public ConsumerRecord<Object, Object> intercept(
            ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
        var header = record.headers().lastHeader(HEADER);
        if (header != null) {
            var value = new String(header.value(), StandardCharsets.UTF_8);
            if (CorrelationIdFilter.VALID_ID.matcher(value).matches()) {
                MDC.put(MDC_KEY, value);
            }
        }
        return record;
    }

    @Override
    public void afterRecord(
            ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
        MDC.remove(MDC_KEY);
    }
}
