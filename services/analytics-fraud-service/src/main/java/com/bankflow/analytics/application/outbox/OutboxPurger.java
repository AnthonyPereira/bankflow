package com.bankflow.analytics.application.outbox;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Supprime les événements publiés depuis plus longtemps que la durée de rétention. */
@Service
public class OutboxPurger {

    private static final Logger log = LoggerFactory.getLogger(OutboxPurger.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration retention;

    OutboxPurger(
            JdbcTemplate jdbc,
            Clock clock,
            @Value("${bankflow.outbox.retention}") Duration retention) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.retention = retention;
    }

    /** Supprime les événements publiés expirés et renvoie leur nombre. */
    @Scheduled(cron = "${bankflow.outbox.purge-cron}")
    @Transactional
    public int purgeExpired() {
        var limit = Timestamp.from(clock.instant().minus(retention));
        int deleted =
                jdbc.update(
                        "DELETE FROM outbox_events WHERE status = 'PUBLISHED'"
                                + " AND published_at < ?",
                        limit);
        if (deleted > 0) {
            log.info("{} événement(s) d'outbox publié(s) supprimé(s)", deleted);
        }
        return deleted;
    }
}
