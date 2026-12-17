package com.bankflow.customer.infrastructure.kafka;

import com.bankflow.customer.application.onboarding.OnboardingSagaService;
import com.bankflow.customer.infrastructure.kafka.exception.InvalidEventException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Consomme les réponses du Banking Service sur {@code bank.onboarding-replies} et fait avancer la
 * saga (ADR-010). Un message inexploitable lève {@link InvalidEventException} : sans nouvelle
 * tentative, il part en Dead Letter Topic {@code bank.onboarding-replies.DLT} et ne bloque jamais
 * la partition. Une réponse dupliquée est acquittée sans effet par la saga.
 */
@Component
class OnboardingReplyConsumer {

    static final String TOPIC = "bank.onboarding-replies";
    static final String GROUP_ID = "customer-service";

    private static final Logger log = LoggerFactory.getLogger(OnboardingReplyConsumer.class);

    private final OnboardingSagaService sagaService;
    private final ObjectMapper objectMapper;

    OnboardingReplyConsumer(OnboardingSagaService sagaService, ObjectMapper objectMapper) {
        this.sagaService = sagaService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TOPIC, groupId = GROUP_ID)
    void consume(ConsumerRecord<String, String> record) {
        var reply = parse(record);
        sagaService.applyReply(
                reply.eventId(), reply.eventType(), reply.sagaId(), reply.customerId());
        if (reply.reason() != null && !reply.reason().isBlank()) {
            log.info("Réponse {} : {}", reply.eventType(), reply.reason());
        }
    }

    private ParsedReply parse(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            throw new InvalidEventException("message vide");
        }
        JsonNode envelope;
        try {
            envelope = objectMapper.readTree(record.value());
        } catch (JacksonException exception) {
            throw new InvalidEventException("JSON illisible");
        }
        var eventType = envelope.path("eventType").asString("");
        if (!eventType.equals("WelcomeAccountOpened")
                && !eventType.equals("WelcomeBonusGranted")
                && !eventType.equals("WelcomeStepFailed")
                && !eventType.equals("WelcomeSkipped")
                && !eventType.equals("WelcomeCancelled")
                && !eventType.equals("WelcomeCancellationRefused")) {
            throw new InvalidEventException("type d'événement inconnu");
        }
        if (envelope.path("eventVersion").asInt(-1) != 1) {
            throw new InvalidEventException("version d'événement non gérée");
        }
        var eventId = parseUuid(envelope.path("eventId").asString(""));
        var payload = envelope.path("payload");
        var sagaId = parseUuid(payload.path("sagaId").asString(""));
        var customerId = parseUuid(payload.path("customerId").asString(""));
        if (eventId == null) {
            throw new InvalidEventException("eventId invalide");
        }
        if (sagaId == null) {
            throw new InvalidEventException("sagaId invalide");
        }
        if (customerId == null) {
            throw new InvalidEventException("customerId invalide");
        }
        var reason = payload.path("reason").asString("");
        return new ParsedReply(eventId, eventType, sagaId, customerId, reason);
    }

    private static UUID parseUuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private record ParsedReply(
            UUID eventId, String eventType, UUID sagaId, UUID customerId, String reason) {}
}
