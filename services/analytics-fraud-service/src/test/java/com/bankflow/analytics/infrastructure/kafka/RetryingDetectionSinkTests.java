package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bankflow.analytics.application.fraud.model.FraudDetection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class RetryingDetectionSinkTests {

    private static final FraudDetection DETECTION =
            new FraudDetection(
                    UUID.randomUUID(),
                    "RAPID_SUCCESSION",
                    "MEDIUM",
                    "description",
                    Instant.parse("2026-12-01T10:00:00Z"),
                    Duration.ofMinutes(2));

    @Test
    void reessaieAvecUneAttenteCroissanteJusquAuSucces() {
        var calls = new AtomicInteger();
        var pauses = new ArrayList<Long>();
        var sink =
                new RetryingDetectionSink(
                        detection -> {
                            if (calls.incrementAndGet() < 4) {
                                throw new IllegalStateException("base indisponible");
                            }
                        },
                        pauses::add,
                        () -> 0L);

        sink.accept(DETECTION);

        assertThat(pauses).containsExactly(1_000L, 2_000L, 4_000L);
    }

    @Test
    void compteLaDureeDesEssaisDansLeDelai() {
        var now = new AtomicLong();
        var calls = new AtomicInteger();
        var sink =
                new RetryingDetectionSink(
                        detection -> {
                            calls.incrementAndGet();
                            // Base injoignable : chaque essai attend 30 s une connexion
                            now.addAndGet(Duration.ofSeconds(30).toNanos());
                            throw new IllegalStateException("base indisponible");
                        },
                        millis -> now.addAndGet(Duration.ofMillis(millis).toNanos()),
                        now::get);

        assertThatThrownBy(() -> sink.accept(DETECTION)).isInstanceOf(IllegalStateException.class);
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    void echoueApresUneAttenteTotaleBornee() {
        var pauses = new ArrayList<Long>();
        var now = new AtomicLong();
        var sink =
                new RetryingDetectionSink(
                        detection -> {
                            throw new IllegalStateException("base indisponible");
                        },
                        millis -> {
                            pauses.add(millis);
                            now.addAndGet(Duration.ofMillis(millis).toNanos());
                        },
                        now::get);

        assertThatThrownBy(() -> sink.accept(DETECTION)).isInstanceOf(IllegalStateException.class);
        assertThat(pauses.stream().mapToLong(Long::longValue).sum())
                .isEqualTo(RetryingDetectionSink.MAX_TOTAL_WAIT.toMillis());
    }
}
