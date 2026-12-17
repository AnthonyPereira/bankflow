package com.bankflow.notification.application.notification;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Supprime les notifications de plus de 180 jours, comme la rétention des topics Kafka. */
@Service
public class NotificationPurger {

    private static final Logger log = LoggerFactory.getLogger(NotificationPurger.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration retention;

    NotificationPurger(
            JdbcTemplate jdbc,
            Clock clock,
            @Value("${bankflow.notifications.purge-retention}") Duration retention) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.retention = retention;
    }

    /** Supprime les notifications créées avant la limite de rétention. */
    @Scheduled(cron = "${bankflow.notifications.purge-cron}")
    @Transactional
    public int purgeExpired() {
        var limit = Timestamp.from(Instant.now(clock).minus(retention));
        int deleted = jdbc.update("DELETE FROM notifications WHERE created_at < ?", limit);
        if (deleted > 0) {
            log.info("{} notification(s) expirée(s) supprimée(s)", deleted);
        }
        return deleted;
    }
}
