package com.bankflow.analytics.application.fraud;

import com.bankflow.analytics.application.fraud.model.FraudDetection;
import com.bankflow.analytics.application.outbox.FraudEvents;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Enregistre une détection de la topologie de fraude : l'alerte OPEN et l'événement {@code
 * FraudAlertDetected} partent dans la même transaction. Aucune alerte n'est créée s'il en existe
 * déjà une pour ce client et cette règle à moins d'une fenêtre de la détection : ni rejeu, ni
 * doublon avec les alertes à UUID aléatoire de la 0.4.0.
 */
@Service
public class FraudDetectionRecorder {

    private final JdbcTemplate jdbc;
    private final FraudEvents events;
    private final AlertCounter alerts;

    FraudDetectionRecorder(JdbcTemplate jdbc, FraudEvents events, AlertCounter alerts) {
        this.jdbc = jdbc;
        this.events = events;
        this.alerts = alerts;
    }

    /**
     * Crée l'alerte si elle n'existe pas encore ; le drapeau démo vient de la copie locale du
     * client.
     */
    @Transactional
    public void record(FraudDetection detection) {
        if (hasNearbyAlert(detection)) {
            return;
        }
        var alertId = detection.computeAlertId();
        var inserted =
                jdbc.update(
                        "INSERT INTO fraud_alerts (id, transfer_id, customer_id, rule_code,"
                                + " severity, description, status, demo, created_at)"
                                + " VALUES (?, NULL, ?, ?, ?, ?, 'OPEN', COALESCE((SELECT demo FROM"
                                + " customer_contacts WHERE customer_id = ?), FALSE), ?)"
                                + " ON CONFLICT (id) DO NOTHING",
                        alertId,
                        detection.customerId(),
                        detection.ruleCode(),
                        detection.severity(),
                        detection.description(),
                        detection.customerId(),
                        Timestamp.from(detection.detectedAt()));
        if (inserted == 0) {
            return;
        }
        alerts.countAfterCommit(detection.ruleCode());
        events.fraudAlertDetected(
                alertId,
                detection.customerId(),
                detection.ruleCode(),
                detection.severity(),
                detection.description(),
                isDemoAlert(alertId),
                detection.detectedAt());
    }

    /** Le drapeau démo vient de la copie locale du client, relue sur l'alerte insérée. */
    private boolean isDemoAlert(UUID alertId) {
        var demo =
                jdbc.queryForObject(
                        "SELECT demo FROM fraud_alerts WHERE id = ?", Boolean.class, alertId);
        return Boolean.TRUE.equals(demo);
    }

    private boolean hasNearbyAlert(FraudDetection detection) {
        var window = detection.dedupWindow();
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM fraud_alerts WHERE customer_id = ?"
                                + " AND rule_code = ? AND created_at > ? AND created_at < ?)",
                        Boolean.class,
                        detection.customerId(),
                        detection.ruleCode(),
                        Timestamp.from(detection.detectedAt().minus(window)),
                        Timestamp.from(detection.detectedAt().plus(window))));
    }
}
