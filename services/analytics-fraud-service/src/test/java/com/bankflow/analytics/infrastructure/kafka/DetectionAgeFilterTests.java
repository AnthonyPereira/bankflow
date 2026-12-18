package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.application.fraud.model.FraudDetection;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DetectionAgeFilterTests {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ArrayList<FraudDetection> recorded = new ArrayList<>();
    private final DetectionAgeFilter filter =
            new DetectionAgeFilter(recorded::add, Duration.ofHours(1), clock, registry);

    private FraudDetection detectedAt(Instant instant) {
        return new FraudDetection(
                UUID.randomUUID(),
                "RAPID_SUCCESSION",
                "MEDIUM",
                "x",
                instant,
                Duration.ofMinutes(2));
    }

    @Test
    void recentDetectionIsRecorded() {
        filter.accept(detectedAt(NOW.minus(Duration.ofMinutes(30))));

        assertThat(recorded).hasSize(1);
        assertThat(registry.find("bankflow.fraud.detections.skipped").counter().count()).isZero();
    }

    @Test
    void oldDetectionIsSkippedAndCounted() {
        filter.accept(detectedAt(NOW.minus(Duration.ofHours(2))));
        filter.accept(detectedAt(NOW.minus(Duration.ofDays(20))));

        assertThat(recorded).isEmpty();
        assertThat(
                        registry.get("bankflow.fraud.detections.skipped")
                                .tag("reason", "too_old")
                                .counter()
                                .count())
                .isEqualTo(2.0);
    }
}
