package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.FraudDetectionRecorder;
import com.bankflow.analytics.application.fraud.config.FraudProperties;
import org.apache.kafka.streams.StreamsBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/**
 * Branche la topologie des règles fenêtrées sur le {@link StreamsBuilder} fourni par Spring Boot
 * (qui active {@code @EnableKafkaStreams} dès que {@code kafka-streams} est présent). La topologie
 * est construite avant le démarrage de l'application Streams.
 */
@Configuration(proxyBeanMethods = false)
class FraudStreamsConfig {

    @Bean
    FraudStreamsTopology fraudStreamsTopology(
            StreamsBuilder builder,
            FraudProperties properties,
            ObjectMapper objectMapper,
            FraudDetectionRecorder recorder,
            @Value("${bankflow.fraud.streams.in-memory-state:false}") boolean inMemoryState) {
        var topology =
                new FraudStreamsTopology(properties, objectMapper, recorder::record, inMemoryState);
        topology.build(builder);
        return topology;
    }
}
