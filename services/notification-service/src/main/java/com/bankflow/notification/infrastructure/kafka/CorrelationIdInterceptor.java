package com.bankflow.notification.infrastructure.kafka;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.stereotype.Component;

/**
 * Replace l'en-tête Kafka {@code correlationId} produit par l'outbox dans le MDC pendant le
 * traitement du message (BF-020-08), puis le retire : les logs JSON du consommateur portent le
 * correlationId de la requête HTTP d'origine. Aucun en-tête n'est réécrit. Une valeur qui ne
 * respecte pas le même motif que {@code CorrelationIdFilter} est traitée comme absente. Le
 * générique est {@code Object} : Spring Boot n'associe à son usine de conteneurs que les beans de
 * type {@code RecordInterceptor<Object, Object>}, et l'intercepteur n'utilise que les en-têtes du
 * message.
 */
@Component
class CorrelationIdInterceptor implements RecordInterceptor<Object, Object> {

    static final String HEADER = "correlationId";
    static final String MDC_KEY = "correlationId";

    // Même motif que infrastructure/web/CorrelationIdFilter : une valeur libre pourrait
    // injecter de fausses lignes dans les logs
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    @Override
    public ConsumerRecord<Object, Object> intercept(
            ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
        var header = record.headers().lastHeader(HEADER);
        if (header != null) {
            var value = new String(header.value(), StandardCharsets.UTF_8);
            if (VALID_ID.matcher(value).matches()) {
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
