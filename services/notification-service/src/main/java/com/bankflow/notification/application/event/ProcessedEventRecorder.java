package com.bankflow.notification.application.event;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Mémorise les événements déjà traités par chaque consommateur (ADR-009, BF-013). */
@Service
public class ProcessedEventRecorder {

    private static final Logger log = LoggerFactory.getLogger(ProcessedEventRecorder.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration retention;

    ProcessedEventRecorder(
            JdbcTemplate jdbc,
            Clock clock,
            @Value("${bankflow.processed-events.retention}") Duration retention) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.retention = retention;
    }

    /**
     * Marque l'événement comme traité, dans la transaction de l'effet métier. Renvoie {@code false}
     * s'il l'était déjà.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId, String consumerName) {
        int inserted =
                jdbc.update(
                        """
                        INSERT INTO processed_events (event_id, consumer_name, processed_at)
                        VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                        """,
                        eventId,
                        consumerName,
                        Timestamp.from(clock.instant()));
        return inserted > 0;
    }

    /** Supprime les événements traités plus anciens que la rétention. */
    @Scheduled(cron = "${bankflow.processed-events.purge-cron}")
    @Transactional
    public int purgeExpired() {
        var limit = Timestamp.from(Instant.now(clock).minus(retention));
        int deleted = jdbc.update("DELETE FROM processed_events WHERE processed_at < ?", limit);
        if (deleted > 0) {
            log.info("{} événement(s) traité(s) expiré(s) supprimé(s)", deleted);
        }
        return deleted;
    }
}
