package com.bankflow.analytics.infrastructure.kafka;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Jauges de l'outbox pour Prometheus : nombre de lignes en attente ({@code PENDING}) et en échec
 * définitif ({@code FAILED}). Les comptes sont rafraîchis toutes les 10 secondes : un scrape
 * n'interroge jamais la base.
 */
@Component
class OutboxMetrics {

    private final JdbcTemplate jdbc;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    OutboxMetrics(MeterRegistry registry, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        Gauge.builder("bankflow.outbox.pending", this, OutboxMetrics::getPendingCount)
                .description("Événements de l'outbox en attente de publication")
                .register(registry);
        Gauge.builder("bankflow.outbox.failed", this, OutboxMetrics::getFailedCount)
                .description("Événements de l'outbox en échec définitif")
                .register(registry);
    }

    @Scheduled(fixedDelayString = "10s")
    void refreshCounts() {
        pending.set(count("PENDING"));
        failed.set(count("FAILED"));
    }

    long getPendingCount() {
        return pending.get();
    }

    long getFailedCount() {
        return failed.get();
    }

    private long count(String status) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE status = ?", Long.class, status);
        return count != null ? count : 0;
    }
}
