package com.bankflow.notification.infrastructure.kafka;

import com.bankflow.notification.infrastructure.kafka.exception.InvalidEventException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.DateTimeException;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.core.JacksonException;

@Configuration(proxyBeanMethods = false)
class KafkaConsumerConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConsumerConfig.class);

    private static final double MULTIPLIER = 2.0;
    private static final int MAX_ATTEMPTS = 10;

    /**
     * Une erreur temporaire (base, SMTP) est retentée 10 fois avec une attente qui double,
     * plafonnée à 60 s (environ 5 minutes, pour couvrir un redémarrage de la base), puis le message
     * part dans {@code <topic>.DLT} (même partition) pour ne jamais bloquer la partition. Une
     * erreur de format est envoyée aussitôt. Aucun journal ne cite la valeur du message : elle peut
     * contenir des données personnelles.
     */
    @Bean
    CommonErrorHandler createErrorHandler(
            KafkaTemplate<String, String> kafkaTemplate,
            MeterRegistry meterRegistry,
            @Value("${bankflow.kafka.retry.initial-interval-ms:1000}") long initialIntervalMs,
            @Value("${bankflow.kafka.retry.max-interval-ms:60000}") long maxIntervalMs) {
        // Suffixe « .DLT » (ADR-009) et même partition que le message d'origine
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
                    log.error(
                            "Message {}-{}@{} envoyé en DLT ({})",
                            record.topic(),
                            record.partition(),
                            record.offset(),
                            describeRootCause(exception));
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
        // Le journal du framework peut citer la cause, donc la valeur : il passe en DEBUG
        handler.setLogLevel(KafkaException.Level.DEBUG);
        return handler;
    }

    private static String describeRootCause(Exception exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause.getClass().getName();
    }
}
