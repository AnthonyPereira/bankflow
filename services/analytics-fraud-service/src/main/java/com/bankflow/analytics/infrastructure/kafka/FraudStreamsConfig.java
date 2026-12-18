package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.FraudDetectionRecorder;
import com.bankflow.analytics.application.fraud.config.FraudProperties;
import org.apache.kafka.streams.StreamsBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafkaStreams;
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
    FraudStreamsTopology fraudStreamsTopology(
            StreamsBuilder builder,
            FraudProperties properties,
            ObjectMapper objectMapper,
            FraudDetectionRecorder recorder,
            @Value("${bankflow.fraud.streams.in-memory-state:false}") boolean inMemoryState,
            @Value("${bankflow.fraud.streams.grace:30s}") java.time.Duration grace) {
        var topology =
                new FraudStreamsTopology(
                        properties, objectMapper, recorder::record, inMemoryState, grace);
        topology.build(builder);
        return topology;
    }
}
