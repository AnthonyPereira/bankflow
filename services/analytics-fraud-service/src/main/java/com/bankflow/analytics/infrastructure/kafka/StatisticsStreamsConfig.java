package com.bankflow.analytics.infrastructure.kafka;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.errors.StreamsUncaughtExceptionHandler.StreamThreadExceptionResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.KafkaStreamsConfiguration;
import org.springframework.kafka.config.StreamsBuilderFactoryBean;
import tools.jackson.databind.ObjectMapper;

/**
 * Topologie séparée des statistiques du jour (BF-022-04) : une deuxième application Streams, avec
 * son propre {@code application.id} ({@code analytics-stats-streams}) et son propre dossier d'état,
 * partage le même cluster et la même borne mémoire RocksDB que les règles de fraude. Spring Kafka
 * n'applique les configurers qu'à la fabrique par défaut : le remplacement d'un thread en échec est
 * donc réglé ici.
 */
@Configuration(proxyBeanMethods = false)
class StatisticsStreamsConfig {

    @Bean("statsStreamsFactory")
    StreamsBuilderFactoryBean createStatsStreamsFactory(
            KafkaConnectionDetails connection,
            MeterRegistry registry,
            @Value("${bankflow.stats.streams.state-dir:${java.io.tmpdir}/analytics-stats-streams}")
                    String stateDir) {
        var config =
                Map.<String, Object>of(
                        StreamsConfig.APPLICATION_ID_CONFIG,
                        "analytics-stats-streams",
                        StreamsConfig.BOOTSTRAP_SERVERS_CONFIG,
                        connection.getStreams().getBootstrapServers(),
                        StreamsConfig.STATE_DIR_CONFIG,
                        stateDir,
                        StreamsConfig.COMMIT_INTERVAL_MS_CONFIG,
                        1000,
                        StreamsConfig.consumerPrefix(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG),
                        "earliest",
                        StreamsConfig.ROCKSDB_CONFIG_SETTER_CLASS_CONFIG,
                        BoundedRocksDbConfig.class);
        var factory = new StreamsBuilderFactoryBean(new KafkaStreamsConfiguration(config));
        var replacements = registry.counter("bankflow.streams.thread.replacements");
        factory.setStreamsUncaughtExceptionHandler(exception -> {
            replacements.increment();
            return StreamThreadExceptionResponse.REPLACE_THREAD;
        });
        factory.setLeaveGroupOnClose(true);
        return factory;
    }

    @Bean
    StatisticsStreamsTopology createStatisticsStreamsTopology(
            @Qualifier("statsStreamsFactory") StreamsBuilder statsBuilder,
            ObjectMapper objectMapper,
            @Value("${bankflow.stats.streams.in-memory-state:false}") boolean inMemoryState,
            MeterRegistry registry) {
        var topology = new StatisticsStreamsTopology(objectMapper, inMemoryState, registry);
        topology.build(statsBuilder);
        return topology;
    }
}
