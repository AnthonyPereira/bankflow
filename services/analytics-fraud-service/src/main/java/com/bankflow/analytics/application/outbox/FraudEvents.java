package com.bankflow.analytics.application.outbox;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Événements métier du Analytics &amp; Fraud Service (contrats {@code contracts/events}). Chaque
 * méthode doit être appelée dans la transaction de la décision.
 */
@Service
public class FraudEvents {

    public static final String TOPIC_TRANSFER_DECISIONS = "bank.transfer-decisions";
    public static final String TOPIC_FRAUD_ALERTS = "bank.fraud-alerts";

    private final OutboxWriter outbox;

    FraudEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    /**
     * Décision de l'administrateur sur une revue (ADR-008, section 2.2 étape 4), publiée avec le
     * compte source comme clé pour que le Banking Service reçoive les décisions dans l'ordre.
     */
    public void transferReviewDecided(
            UUID reviewId,
            UUID transferId,
            UUID sourceAccountId,
            String decision,
            String reason,
            Instant decidedAt) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("transferId", transferId.toString());
        payload.put("decision", decision);
        payload.put("reason", reason);
        outbox.append(
                "TRANSFER_REVIEW",
                reviewId,
                "TransferReviewDecided",
                TOPIC_TRANSFER_DECISIONS,
                sourceAccountId.toString(),
                payload,
                decidedAt);
    }

    /**
     * Alerte de fraude détectée : par une règle fenêtrée (BF-015) ou par la revue des virements
     * HIGH_AMOUNT (ADR-008, section 2.2). Publiée avec le client comme clé pour que les alertes
     * d'un même client restent ordonnées.
     */
    public void fraudAlertDetected(
            UUID alertId,
            UUID customerId,
            String ruleCode,
            String severity,
            String description,
            boolean demo,
            Instant occurredAt) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("alertId", alertId.toString());
        payload.put("customerId", customerId.toString());
        payload.put("ruleCode", ruleCode);
        payload.put("severity", severity);
        payload.put("description", description);
        payload.put("demo", demo);
        outbox.append(
                "FRAUD_ALERT",
                alertId,
                "FraudAlertDetected",
                TOPIC_FRAUD_ALERTS,
                customerId.toString(),
                payload,
                occurredAt);
    }
}
