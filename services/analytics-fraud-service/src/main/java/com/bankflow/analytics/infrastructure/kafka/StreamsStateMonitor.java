package com.bankflow.analytics.infrastructure.kafka;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.streams.KafkaStreams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * Suit l'état de l'application Kafka Streams : journalise les transitions, alimente la jauge {@code
 * bankflow.streams.state} (1 si RUNNING ou REBALANCING, 0 sinon) et sert d'indicateur {@code
 * streams}. Comme la sonde Kafka, il renvoie UNKNOWN et jamais DOWN, et n'est pas dans le groupe
 * readiness : le service reste utilisable sans Streams.
 */
class StreamsStateMonitor implements KafkaStreams.StateListener, HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(StreamsStateMonitor.class);

    private final AtomicReference<KafkaStreams.State> state =
            new AtomicReference<>(KafkaStreams.State.CREATED);

    StreamsStateMonitor(MeterRegistry registry) {
        Gauge.builder("bankflow.streams.state", this, monitor -> monitor.isActive() ? 1 : 0)
                .description("1 si Kafka Streams est RUNNING ou REBALANCING, 0 sinon")
                .register(registry);
    }

    @Override
    public void onChange(KafkaStreams.State newState, KafkaStreams.State oldState) {
        state.set(newState);
        log.info("Kafka Streams : {} -> {}", oldState, newState);
    }

    boolean isActive() {
        var current = state.get();
        return current == KafkaStreams.State.RUNNING || current == KafkaStreams.State.REBALANCING;
    }

    @Override
    public Health health() {
        var current = state.get();
        var builder = isActive() ? Health.up() : Health.unknown();
        return builder.withDetail("state", current.name()).build();
    }
}
