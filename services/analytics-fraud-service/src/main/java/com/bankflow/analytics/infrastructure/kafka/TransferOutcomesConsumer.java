package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.TransferReviewService;
import com.bankflow.analytics.infrastructure.kafka.exception.InvalidEventException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Consomme les refus de virements ({@code bank.transfer-outcomes}) publiés par le Banking Service
 * et passe la revue du virement REJECTED avec son alerte {@code HIGH_AMOUNT} REVIEWED (ADR-008). Le
 * topic peut porter d'autres faits sur l'issue d'un virement : ils sont ignorés sans Dead Letter
 * Topic. Un message illisible ou sans les champs obligatoires du type connu part en Dead Letter
 * Topic.
 */
@Component
class TransferOutcomesConsumer {

    private static final String HANDLED_TYPE = "TransferRejected";

    private final TransferReviewService reviewService;
    private final ObjectMapper objectMapper;

    TransferOutcomesConsumer(TransferReviewService reviewService, ObjectMapper objectMapper) {
        this.reviewService = reviewService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "bank.transfer-outcomes", groupId = "analytics-fraud-service")
    void consumeTransferOutcome(String message) {
        var rejected = parse(message);
        if (rejected != null) {
            reviewService.recordRejected(rejected);
        }
    }

    /** Renvoie le refus à traiter, ou {@code null} pour un type d'événement ignoré. */
    private TransferReviewService.TransferRejected parse(String message) {
        if (message == null) {
            throw new InvalidEventException("Message illisible");
        }
        JsonNode envelope;
        try {
            envelope = objectMapper.readTree(message);
        } catch (JacksonException exception) {
            throw new InvalidEventException("Message illisible");
        }
        var eventId = EventEnvelopes.requireUuid(envelope, "eventId");
        var type = EventEnvelopes.requireText(envelope, "eventType");
        if (!HANDLED_TYPE.equals(type)) {
            return null;
        }
        EventEnvelopes.requireVersionOne(envelope);
        var payload = envelope.path("payload");
        var reasonNode = payload.path("reason");
        String reason =
                reasonNode.isString() && !reasonNode.asString().isBlank()
                        ? reasonNode.asString()
                        : null;
        return new TransferReviewService.TransferRejected(
                eventId,
                EventEnvelopes.requireUuid(payload, "transferId"),
                EventEnvelopes.requireText(payload, "reasonCode"),
                reason,
                EventEnvelopes.requireInstant(envelope, "occurredAt"));
    }
}
