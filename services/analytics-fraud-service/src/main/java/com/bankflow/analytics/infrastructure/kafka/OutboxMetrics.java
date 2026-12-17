package com.bankflow.analytics.infrastructure.kafka;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Jauges de l'outbox pour Prometheus : nombre de lignes en attente ({@code PENDING}) et en échec
 * définitif ({@code FAILED}). Les comptes sont recalculés en base au plus souvent toutes les quinze
 * secondes : la valeur est mise en cache pour ne pas interroger la base à chaque scrape.
 */
@Component
class OutboxMetrics {

    private static final Duration CACHE_TTL = Duration.ofSeconds(15);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private volatile Instant refreshedAt;
    private volatile long pending;
    private volatile long failed;

    OutboxMetrics(MeterRegistry registry, JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        Gauge.builder("bankflow.outbox.pending", this, OutboxMetrics::pendingValue)
                .description("Événements de l'outbox en attente de publication")
                .register(registry);
        Gauge.builder("bankflow.outbox.failed", this, OutboxMetrics::failedValue)
                .description("Événements de l'outbox en échec définitif")
                .register(registry);
    }

    private double pendingValue() {
        refreshIfNeeded();
        return pending;
    }

    private double failedValue() {
        refreshIfNeeded();
        return failed;
    }

    private synchronized void refreshIfNeeded() {
        var now = Instant.now(clock);
        if (refreshedAt != null && refreshedAt.plus(CACHE_TTL).isAfter(now)) {
            return;
        }
        pending = count("PENDING");
        failed = count("FAILED");
        refreshedAt = now;
    }

    private long count(String status) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE status = ?", Long.class, status);
        return count != null ? count : 0;
    }
}
