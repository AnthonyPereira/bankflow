package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.TransferReviewService;
import com.bankflow.analytics.infrastructure.kafka.exception.InvalidEventException;
import java.math.BigDecimal;
import java.util.Set;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Consomme les demandes de revue ({@code bank.transfer-reviews}) publiées par le Banking Service et
 * crée la revue OPEN avec son alerte {@code HIGH_AMOUNT} (ADR-008). Un message invalide ou d'un
 * type inconnu part en Dead Letter Topic.
 */
@Component
class TransferReviewsConsumer {

    private static final Set<String> HANDLED_TYPES = Set.of("TransferReviewRequested");

    private final TransferReviewService reviewService;
    private final ObjectMapper objectMapper;

    TransferReviewsConsumer(TransferReviewService reviewService, ObjectMapper objectMapper) {
        this.reviewService = reviewService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "bank.transfer-reviews", groupId = "analytics-fraud-service")
    void consumeReviewRequested(String message) {
        reviewService.recordRequested(parse(message));
    }

    private TransferReviewService.TransferReviewRequested parse(String message) {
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
        if (!HANDLED_TYPES.contains(type)) {
            throw new InvalidEventException("Type d'événement inconnu");
        }
        EventEnvelopes.requireVersionOne(envelope);
        var payload = envelope.path("payload");
        var demoNode = payload.path("demo");
        boolean demo = demoNode.isBoolean() && demoNode.asBoolean();
        return new TransferReviewService.TransferReviewRequested(
                eventId,
                EventEnvelopes.requireUuid(payload, "transferId"),
                EventEnvelopes.requireUuid(payload, "sourceAccountId"),
                EventEnvelopes.requireUuid(payload, "sourceCustomerId"),
                EventEnvelopes.requireUuid(payload, "destinationAccountId"),
                EventEnvelopes.requireUuid(payload, "destinationCustomerId"),
                requireAmount(payload),
                EventEnvelopes.requireText(payload, "currency"),
                demo,
                EventEnvelopes.requireInstant(envelope, "occurredAt"));
    }

    /** Montant décimal exact en texte, jamais un nombre JSON. */
    private static BigDecimal requireAmount(JsonNode payload) {
        var text = EventEnvelopes.requireText(payload, "amount");
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException exception) {
            throw new InvalidEventException("Champ amount n'est pas un montant");
        }
    }
}
