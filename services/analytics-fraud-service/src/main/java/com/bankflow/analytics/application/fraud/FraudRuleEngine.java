package com.bankflow.analytics.application.fraud;

import com.bankflow.analytics.application.fraud.model.CustomerOperation;
import com.bankflow.analytics.application.fraud.rule.FraudRule;
import com.bankflow.analytics.application.outbox.FraudEvents;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Évalue les règles de fraude fenêtrées (BF-015) après chaque opération bancaire consommée :
 * enregistre l'opération, applique chaque règle sur l'historique de la fenêtre, puis crée au plus
 * une alerte par (client, règle) par fenêtre, publiée dans l'outbox. Le virement n'est jamais
 * annulé. S'exécute dans la transaction du traitement idempotent de l'événement.
 */
@Service
public class FraudRuleEngine {

    private final CustomerOperationHistory history;
    private final List<FraudRule> rules;
    private final FraudEvents events;
    private final JdbcTemplate jdbc;
    private final MeterRegistry meters;

    FraudRuleEngine(
            CustomerOperationHistory history,
            List<FraudRule> rules,
            FraudEvents events,
            JdbcTemplate jdbc,
            MeterRegistry meters) {
        this.history = history;
        this.rules = rules;
        this.events = events;
        this.jdbc = jdbc;
        this.meters = meters;
    }

    /** Applique les règles aux opérations d'un même événement bancaire. */
    public void evaluate(List<CustomerOperation> operations) {
        for (var operation : operations) {
            history.record(operation);
            for (var rule : rules) {
                var since = operation.occurredAt().minus(rule.window());
                rule.description(
                                history.since(
                                        operation.customerId(), since, operation.occurredAt()),
                                operation)
                        .ifPresent(description -> createAlert(rule, operation, description));
            }
        }
    }

    /**
     * Crée l'alerte OPEN et publie {@code FraudAlertDetected}, sauf si une alerte de la même règle
     * pour ce client existe déjà dans la fenêtre. Le drapeau {@code demo} vient de la copie locale
     * du client ; un client inconnu est traité comme réel.
     */
    private void createAlert(FraudRule rule, CustomerOperation operation, String description) {
        var windowStart = Timestamp.from(operation.occurredAt().minus(rule.window()));
        // La déduplication est bornée par occurredAt : une alerte créée après l'opération
        // évaluée (rejeu, ordre d'arrivée différent) ne masque pas celle-ci.
        var existing =
                jdbc.queryForObject(
                        "SELECT count(*) FROM fraud_alerts WHERE customer_id = ?"
                                + " AND rule_code = ? AND created_at >= ? AND created_at <= ?",
                        Long.class,
                        operation.customerId(),
                        rule.code(),
                        windowStart,
                        Timestamp.from(operation.occurredAt()));
        if (existing != null && existing > 0) {
            return;
        }
        var alertId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fraud_alerts (id, transfer_id, customer_id, rule_code, severity,"
                        + " description, status, demo, created_at)"
                        + " VALUES (?, NULL, ?, ?, ?, ?, 'OPEN', COALESCE((SELECT demo FROM"
                        + " customer_contacts WHERE customer_id = ?), FALSE), ?)",
                alertId,
                operation.customerId(),
                rule.code(),
                rule.severity(),
                description,
                operation.customerId(),
                Timestamp.from(operation.occurredAt()));
        meters.counter("bankflow.fraud.alerts", "rule", rule.code()).increment();
        events.fraudAlertDetected(
                alertId,
                operation.customerId(),
                rule.code(),
                rule.severity(),
                description,
                operation.occurredAt());
    }
}
