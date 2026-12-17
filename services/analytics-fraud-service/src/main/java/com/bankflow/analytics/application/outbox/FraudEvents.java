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
}
