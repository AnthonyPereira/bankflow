package com.bankflow.analytics.application.fraud;

import com.bankflow.analytics.application.fraud.model.CustomerOperation;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Historique des opérations par client, table {@code customer_operations} (BF-015). Une opération
 * est insérée une seule fois : son identifiant est celui de l'événement source.
 */
@Service
public class CustomerOperationHistory {

    private final JdbcTemplate jdbc;

    CustomerOperationHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Mémorise l'opération ; un événement déjà vu est ignoré. */
    public void record(CustomerOperation operation) {
        jdbc.update(
                "INSERT INTO customer_operations (operation_id, customer_id, kind, amount,"
                        + " currency, occurred_at) VALUES (?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (operation_id) DO NOTHING",
                operation.eventId(),
                operation.customerId(),
                operation.kind(),
                operation.amount(),
                operation.currency(),
                Timestamp.from(operation.occurredAt()));
    }

    /**
     * Opérations du client dans la fenêtre {@code [from, until]}, de la plus ancienne à la plus
     * récente. La borne haute exclut les opérations postérieures à celle évaluée : une opération
     * rejouée ou ancienne ne voit jamais l'avenir.
     */
    public List<CustomerOperation> since(UUID customerId, Instant from, Instant until) {
        return jdbc.query(
                "SELECT operation_id, customer_id, kind, amount, currency, occurred_at"
                        + " FROM customer_operations WHERE customer_id = ? AND occurred_at >= ?"
                        + " AND occurred_at <= ?"
                        + " ORDER BY occurred_at",
                (rs, row) ->
                        new CustomerOperation(
                                rs.getObject("operation_id", UUID.class),
                                rs.getObject("customer_id", UUID.class),
                                rs.getString("kind"),
                                rs.getBigDecimal("amount"),
                                rs.getString("currency"),
                                rs.getTimestamp("occurred_at").toInstant()),
                customerId,
                Timestamp.from(from),
                Timestamp.from(until));
    }
}
