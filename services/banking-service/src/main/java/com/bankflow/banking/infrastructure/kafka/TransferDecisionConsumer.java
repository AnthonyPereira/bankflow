package com.bankflow.banking.infrastructure.kafka;

import com.bankflow.banking.application.transfer.TransferDecision;
import com.bankflow.banking.application.transfer.TransferDecisionService;
import com.bankflow.banking.infrastructure.kafka.exception.InvalidEventException;
import java.util.Set;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Décisions des conseillers sur les virements en attente de revue (ADR-008). Un message
 * inexploitable lève {@link InvalidEventException} : sans nouvelle tentative, il part en Dead
 * Letter Topic {@code bank.transfer-decisions.DLT} et ne bloque jamais la partition. Un {@code
 * eventId} déjà traité, ou une décision postérieure à une autre, est acquitté sans effet.
 */
@Component
class TransferDecisionConsumer {

    static final String TOPIC = "bank.transfer-decisions";
    static final String GROUP_ID = "banking-service";

    private static final Set<String> DECISIONS = Set.of("APPROVED", "REJECTED");
    private static final int MAX_REASON_LENGTH = 280;

    private final TransferDecisionService decisions;
    private final ObjectMapper objectMapper;

    TransferDecisionConsumer(TransferDecisionService decisions, ObjectMapper objectMapper) {
        this.decisions = decisions;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TOPIC, groupId = GROUP_ID)
    void consumeTransferDecision(String message) {
        var event = parseEvent(message);
        try {
            decisions.decide(event.eventId(), event.transferId(), event.decision(), event.reason());
        } catch (TransferDecisionService.InvalidTransferEventException exception) {
            // Virement inconnu : aucune relance ne le fera apparaître, message envoyé en DLT.
            throw new InvalidEventException(exception.getMessage());
        }
    }

    private record DecisionEvent(
            UUID eventId, UUID transferId, TransferDecision decision, String reason) {}

    private DecisionEvent parseEvent(String message) {
        if (message == null) {
            throw new InvalidEventException("message vide");
        }
        JsonNode envelope;
        try {
            envelope = objectMapper.readTree(message);
        } catch (JacksonException exception) {
            throw new InvalidEventException("JSON illisible");
        }
        var type = readText(envelope, "eventType");
        if (type == null || !"TransferReviewDecided".equals(type)) {
            throw new InvalidEventException("type d'événement inconnu");
        }
        if (!envelope.path("eventVersion").isInt() || envelope.get("eventVersion").asInt() != 1) {
            throw new InvalidEventException("version d'événement non gérée");
        }
        var eventId = parseUuid(readText(envelope, "eventId"), "eventId");
        var payload = envelope.path("payload");
        var transferId = parseUuid(readText(payload, "transferId"), "transferId");
        var decisionText = readText(payload, "decision");
        if (decisionText == null || !DECISIONS.contains(decisionText)) {
            throw new InvalidEventException("decision invalide");
        }
        var reason = readText(payload, "reason");
        if (reason != null && reason.length() > MAX_REASON_LENGTH) {
            throw new InvalidEventException("reason trop longue");
        }
        return new DecisionEvent(
                eventId, transferId, TransferDecision.valueOf(decisionText), reason);
    }

    private static UUID parseUuid(String text, String field) {
        if (text == null) {
            throw new InvalidEventException(field + " absent");
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            throw new InvalidEventException(field + " invalide");
        }
    }

    private static String readText(JsonNode node, String field) {
        var value = node.path(field);
        return value.isString() ? value.asString() : null;
    }
}
