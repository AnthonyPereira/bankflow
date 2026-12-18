package com.bankflow.customer.infrastructure.kafka;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Jauges de l'outbox pour Prometheus : nombre de lignes en attente ({@code PENDING}) et en échec
 * définitif ({@code FAILED}). Les comptes sont recalculés en base par une tâche planifiée (toutes
 * les dix secondes après le précédent passage) : les jauges ne font que lire les valeurs mémoires
 * et n'interrogent jamais la base pendant le scrape. Une erreur de base journalise la tâche et
 * conserve les dernières valeurs connues.
 */
@Component
class OutboxMetrics {

    private static final Logger log = LoggerFactory.getLogger(OutboxMetrics.class);

    private final JdbcTemplate jdbc;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    OutboxMetrics(MeterRegistry registry, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        Gauge.builder("bankflow.outbox.pending", pending, AtomicLong::get)
                .description("Événements de l'outbox en attente de publication")
                .register(registry);
        Gauge.builder("bankflow.outbox.failed", failed, AtomicLong::get)
                .description("Événements de l'outbox en échec définitif")
                .register(registry);
    }

    double getPendingCount() {
        return pending.get();
    }

    double getFailedCount() {
        return failed.get();
    }

    @Scheduled(fixedDelay = 10_000)
    public void refresh() {
        try {
            pending.set(count("PENDING"));
            failed.set(count("FAILED"));
        } catch (RuntimeException exception) {
            log.warn("Compteurs de l'outbox non rafraîchis : {}", exception.toString());
        }
    }

    private long count(String status) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE status = ?", Long.class, status);
        return count != null ? count : 0;
    }
}
