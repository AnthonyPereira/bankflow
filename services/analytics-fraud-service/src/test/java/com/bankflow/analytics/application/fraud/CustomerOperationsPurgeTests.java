package com.bankflow.analytics.application.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsTestSupport;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Purge planifiée de {@code customer_operations} : les opérations de plus de 35 jours sont
 * supprimées, les récentes sont conservées.
 */
class CustomerOperationsPurgeTests extends AnalyticsTestSupport {

    @Autowired private CustomerOperationsPurger purger;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void laPurgeSupprimeLesOperationsAnciennesEtGardeLesRecentes() {
        var customer = UUID.randomUUID();
        var oldOperation = insertOperation(customer, Instant.now().minus(Duration.ofDays(36)));
        var recentOperation = insertOperation(customer, Instant.now().minus(Duration.ofDays(1)));

        int deleted = purger.purgeExpired();

        assertThat(deleted).isEqualTo(1);
        assertThat(operationExists(oldOperation)).isFalse();
        assertThat(operationExists(recentOperation)).isTrue();
    }

    private UUID insertOperation(UUID customerId, Instant occurredAt) {
        var operationId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO customer_operations (operation_id, customer_id, kind, amount,"
                        + " currency, occurred_at)"
                        + " VALUES (?, ?, 'TRANSFER_OUT', 6000.00, 'EUR', ?)",
                operationId,
                customerId,
                Timestamp.from(occurredAt));
        return operationId;
    }

    private boolean operationExists(UUID operationId) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM customer_operations WHERE operation_id = ?",
                        Integer.class,
                        operationId);
        return count != null && count > 0;
    }
}
