package com.bankflow.analytics.application.fraud;

import com.bankflow.analytics.application.fraud.model.FraudDetection;
import com.bankflow.analytics.application.outbox.FraudEvents;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Enregistre une détection de la topologie de fraude : l'alerte OPEN et l'événement {@code
 * FraudAlertDetected} partent dans la même transaction. L'identifiant de l'alerte étant
 * déterministe, un rejeu ne crée ni alerte ni événement en double.
 */
@Service
public class FraudDetectionRecorder {

    private final JdbcTemplate jdbc;
    private final FraudEvents events;
    private final MeterRegistry meters;

    FraudDetectionRecorder(JdbcTemplate jdbc, FraudEvents events, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.events = events;
        this.meters = meters;
    }

    /**
     * Crée l'alerte si elle n'existe pas encore ; le drapeau démo vient de la copie locale du
     * client.
     */
    @Transactional
    public void record(FraudDetection detection) {
        var alertId = detection.alertId();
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
        meters.counter("bankflow.fraud.alerts", "rule", detection.ruleCode()).increment();
        events.fraudAlertDetected(
                alertId,
                detection.customerId(),
                detection.ruleCode(),
                detection.severity(),
                detection.description(),
                detection.detectedAt());
    }
}
