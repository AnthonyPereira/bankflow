package com.bankflow.customer.application.event;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Mémorise les événements déjà traités par chaque consommateur (table {@code processed_events}) :
 * un message relivré par Kafka n'a ainsi aucun second effet.
 */
@Service
public class ProcessedEventRecorder {

    private static final Logger log = LoggerFactory.getLogger(ProcessedEventRecorder.class);

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final Duration retention;

    ProcessedEventRecorder(
            JdbcTemplate jdbcTemplate,
            Clock clock,
            @Value("${bankflow.processed-events.retention}") Duration retention) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.retention = retention;
    }

    /**
     * Enregistre l'événement dans la transaction de l'appelant, pour que l'effet métier et la
     * marque réussissent ou échouent ensemble.
     *
     * @return {@code true} si l'événement n'avait pas encore été traité par ce consommateur
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId, String consumerName) {
        var inserted =
                jdbcTemplate.update(
                        "INSERT INTO processed_events (event_id, consumer_name, processed_at)"
                                + " VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                        eventId,
                        consumerName,
                        Timestamp.from(clock.instant()));
        return inserted == 1;
    }

    /** Supprime les événements traités depuis plus longtemps que la rétention. */
    @Scheduled(cron = "${bankflow.processed-events.purge-cron}")
    @Transactional
    public int purgeExpired() {
        var deleted =
                jdbcTemplate.update(
                        "DELETE FROM processed_events WHERE processed_at < ?",
                        Timestamp.from(clock.instant().minus(retention)));
        if (deleted > 0) {
            log.info("{} événement(s) traité(s) purgé(s)", deleted);
        }
        return deleted;
    }
}
