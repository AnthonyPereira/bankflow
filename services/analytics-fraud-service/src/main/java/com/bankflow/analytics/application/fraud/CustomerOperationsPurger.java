package com.bankflow.analytics.application.fraud;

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

/** Supprime les opérations des clients vieillies au-delà de la durée de rétention. */
@Service
public class CustomerOperationsPurger {

    private static final Logger log = LoggerFactory.getLogger(CustomerOperationsPurger.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration retention;

    CustomerOperationsPurger(
            JdbcTemplate jdbc,
            Clock clock,
            @Value("${bankflow.customer-operations.retention}") Duration retention) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.retention = retention;
    }

    /** Supprime les opérations plus anciennes que la rétention et renvoie leur nombre. */
    @Scheduled(cron = "${bankflow.customer-operations.purge-cron}")
    @Transactional
    public int purgeExpired() {
        var limit = Timestamp.from(clock.instant().minus(retention));
        int deleted = jdbc.update("DELETE FROM customer_operations WHERE occurred_at < ?", limit);
        if (deleted > 0) {
            log.info("{} opération(s) de client expirée(s) supprimée(s)", deleted);
        }
        return deleted;
    }
}
