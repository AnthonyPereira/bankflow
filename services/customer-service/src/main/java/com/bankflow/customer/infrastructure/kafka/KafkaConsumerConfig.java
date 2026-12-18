package com.bankflow.customer.infrastructure.kafka;

import com.bankflow.customer.infrastructure.kafka.exception.InvalidEventException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.DateTimeException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.core.JacksonException;

/**
 * Erreurs du consommateur : les erreurs permanentes partent directement en Dead Letter Topic
 * ({@code <topic>.DLT}), les autres sont retentées 10 fois (de 1 s à 60 s, environ 5 minutes, pour
 * couvrir un redémarrage de la base) puis y partent aussi. Un message en DLT ne bloque jamais la
 * partition.
 */
@Configuration(proxyBeanMethods = false)
class KafkaConsumerConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConsumerConfig.class);

    private static final int MAX_ATTEMPTS = 10;
    private static final double MULTIPLIER = 2.0;

    /**
     * Le journal n'écrit jamais la valeur du message, qui contient des données personnelles : seuls
     * le topic, la partition, l'offset et le type de la cause racine sont écrits. Le journal du
     * framework, qui pourrait citer la valeur, est descendu au niveau DEBUG.
     */
    @Bean("kafkaErrorHandler")
    DefaultErrorHandler createErrorHandler(
            KafkaTemplate<String, String> kafkaTemplate,
            MeterRegistry meterRegistry,
            @Value("${bankflow.kafka.retry.initial-interval-ms:1000}") long initialIntervalMs,
            @Value("${bankflow.kafka.retry.max-interval-ms:60000}") long maxIntervalMs) {
        var publisher =
                new DeadLetterPublishingRecoverer(
                        kafkaTemplate,
                        (record, exception) ->
                                new TopicPartition(record.topic() + ".DLT", record.partition()));
        ConsumerRecordRecoverer recoverer =
                (record, exception) -> {
                    // Le tag topic désigne la Dead Letter Topic de destination (ADR-009)
                    meterRegistry
                            .counter("bankflow.dlt.messages", "topic", record.topic() + ".DLT")
                            .increment();
                    logDeadLetter(record, exception);
                    publisher.accept(record, exception);
                };
        var backOff = new ExponentialBackOff(initialIntervalMs, MULTIPLIER);
        backOff.setMaxInterval(maxIntervalMs);
        backOff.setMaxAttempts(MAX_ATTEMPTS);
        var handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(
                InvalidEventException.class,
                IllegalArgumentException.class,
                JacksonException.class,
                DateTimeException.class);
        handler.setLogLevel(KafkaException.Level.DEBUG);
        return handler;
    }

    private static void logDeadLetter(ConsumerRecord<?, ?> record, Exception exception) {
        log.error(
                "Message {}-{}@{} envoyé en DLT ({})",
                record.topic(),
                record.partition(),
                record.offset(),
                findRootCause(exception).getClass().getName());
    }

    private static Throwable findRootCause(Throwable exception) {
        var cause = exception;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }
}
