package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.FraudDetectionRecorder;
import com.bankflow.analytics.application.fraud.config.FraudProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.errors.StreamsUncaughtExceptionHandler.StreamThreadExceptionResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafkaStreams;
import org.springframework.kafka.annotation.KafkaStreamsDefaultConfiguration;
import org.springframework.kafka.config.StreamsBuilderFactoryBeanConfigurer;
import tools.jackson.databind.ObjectMapper;

/**
 * Branche la topologie des règles fenêtrées sur le {@link StreamsBuilder} de Spring Kafka.
 * {@code @EnableKafkaStreams} crée ce builder (Spring Boot ne l'active pas seul) et Boot en lit la
 * configuration dans {@code spring.kafka.streams.*}. La topologie est construite avant le démarrage
 * de l'application Streams, qui se lance en tâche de fond sans bloquer le démarrage du service.
 */
@Configuration(proxyBeanMethods = false)
@EnableKafkaStreams
class FraudStreamsConfig {

    @Bean
    FraudStreamsTopology createFraudStreamsTopology(
            @Qualifier(KafkaStreamsDefaultConfiguration.DEFAULT_STREAMS_BUILDER_BEAN_NAME)
                    StreamsBuilder builder,
            FraudProperties properties,
            ObjectMapper objectMapper,
            FraudDetectionRecorder recorder,
            @Value("${bankflow.fraud.streams.in-memory-state:false}") boolean inMemoryState,
            @Value("${bankflow.fraud.streams.grace:10m}") Duration grace,
            @Value("${bankflow.fraud.streams.max-detection-age:24h}") Duration maxDetectionAge,
            Clock clock,
            MeterRegistry registry) {
        var sink =
                new DetectionAgeFilter(
                        new RetryingDetectionSink(recorder::record),
                        maxDetectionAge,
                        clock,
                        registry);
        var topology =
                new FraudStreamsTopology(
                        properties, objectMapper, sink, inMemoryState, grace, registry);
        topology.build(builder);
        return topology;
    }

    @Bean
    StreamsStateMonitor createStreamsStateMonitor(MeterRegistry registry) {
        return new StreamsStateMonitor(registry);
    }

    /**
     * Un thread Streams en échec est remplacé au lieu d'arrêter l'application ; les transitions
     * d'état sont journalisées et suivies par la jauge et l'indicateur de santé. Les remplacements
     * sont comptés.
     */
    @Bean
    StreamsBuilderFactoryBeanConfigurer configureStreamsFailureHandling(
            StreamsStateMonitor monitor, MeterRegistry registry) {
        var replacements = registry.counter("bankflow.streams.thread.replacements");
        return factory -> {
            factory.setStreamsUncaughtExceptionHandler(exception -> {
                replacements.increment();
                return StreamThreadExceptionResponse.REPLACE_THREAD;
            });
            // Sans départ explicite, un redémarrage attend l'expiration de l'ancien membre (45 s)
            factory.setLeaveGroupOnClose(true);
            factory.setStateListener(monitor);
        };
    }
}
