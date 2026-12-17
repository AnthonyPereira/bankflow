package com.bankflow.analytics.application.fraud;

import com.bankflow.analytics.application.fraud.exception.AlertNotFoundException;
import com.bankflow.analytics.application.fraud.exception.InvalidAlertStatusException;
import com.bankflow.analytics.application.fraud.model.FraudAlert;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Alertes de fraude (BF-015) : liste paginée pour l'administrateur, du plus récent au plus ancien,
 * et changement de statut atomique. Un administrateur de démonstration ne voit que les alertes
 * {@code demo = true}.
 */
@Service
public class FraudAlertService {

    private static final String SELECT_COLUMNS =
            "id, transfer_id, customer_id, rule_code, severity, description, status, demo,"
                    + " created_at";

    private final JdbcTemplate jdbc;

    FraudAlertService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Page d'alertes filtrée, triée du plus récent au plus ancien. */
    public List<FraudAlert> list(
            Optional<String> status,
            Optional<String> ruleCode,
            boolean demoOnly,
            int page,
            int size) {
        var where = new StringBuilder();
        var params = new ArrayList<Object>();
        status.ifPresent(value -> {
            where.append(where.isEmpty() ? " WHERE" : " AND").append(" status = ?");
            params.add(value);
        });
        ruleCode.ifPresent(value -> {
            where.append(where.isEmpty() ? " WHERE" : " AND").append(" rule_code = ?");
            params.add(value);
        });
        if (demoOnly) {
            where.append(where.isEmpty() ? " WHERE" : " AND").append(" demo = TRUE");
        }
        where.append(" ORDER BY created_at DESC LIMIT ? OFFSET ?");
        params.add(size);
        params.add((long) page * size);
        return jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM fraud_alerts" + where,
                FraudAlertService::mapRow,
                params.toArray());
    }

    public long count(Optional<String> status, Optional<String> ruleCode, boolean demoOnly) {
        var where = new StringBuilder();
        var params = new ArrayList<Object>();
        status.ifPresent(value -> {
            where.append(where.isEmpty() ? " WHERE" : " AND").append(" status = ?");
            params.add(value);
        });
        ruleCode.ifPresent(value -> {
            where.append(where.isEmpty() ? " WHERE" : " AND").append(" rule_code = ?");
            params.add(value);
        });
        if (demoOnly) {
            where.append(where.isEmpty() ? " WHERE" : " AND").append(" demo = TRUE");
        }
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM fraud_alerts" + where, Long.class, params.toArray());
        return count != null ? count : 0;
    }

    /** Passe l'alerte au statut demandé ; inconnue ou invisible pour cet admin : 404. */
    @Transactional
    public FraudAlert changeStatus(UUID alertId, boolean demoOnly, String status) {
        var alert = findVisible(alertId, demoOnly);
        jdbc.update("UPDATE fraud_alerts SET status = ? WHERE id = ?", status, alertId);
        return new FraudAlert(
                alert.id(),
                alert.transferId(),
                alert.customerId(),
                alert.ruleCode(),
                alert.severity(),
                alert.description(),
                status,
                alert.demo(),
                alert.createdAt());
    }

    private FraudAlert findVisible(UUID alertId, boolean demoOnly) {
        var alerts =
                jdbc.query(
                        "SELECT " + SELECT_COLUMNS + " FROM fraud_alerts WHERE id = ?",
                        FraudAlertService::mapRow,
                        alertId);
        // Un administrateur de démonstration ne voit que les alertes de démonstration : 404 sinon
        return alerts.stream()
                .filter(alert -> !demoOnly || alert.demo())
                .findFirst()
                .orElseThrow(AlertNotFoundException::new);
    }

    private static FraudAlert mapRow(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new FraudAlert(
                rs.getObject("id", UUID.class),
                rs.getObject("transfer_id", UUID.class),
                rs.getObject("customer_id", UUID.class),
                rs.getString("rule_code"),
                rs.getString("severity"),
                rs.getString("description"),
                rs.getString("status"),
                rs.getBoolean("demo"),
                rs.getTimestamp("created_at").toInstant());
    }

    /** Vérifie que le statut demandé existe, sinon 400. */
    public static void requireKnownStatus(String status) {
        if (!List.of("OPEN", "REVIEWED", "DISMISSED").contains(status)) {
            throw new InvalidAlertStatusException("Statut d'alerte inconnu");
        }
    }
}
