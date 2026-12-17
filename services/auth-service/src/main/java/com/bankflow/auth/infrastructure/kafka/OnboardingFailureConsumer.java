package com.bankflow.auth.infrastructure.kafka;

import com.bankflow.auth.application.onboarding.OnboardingFailureService;
import com.bankflow.auth.infrastructure.kafka.exception.InvalidEventException;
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
 * Désactive les utilisateurs dont l'inscription a échoué, à partir de {@code OnboardingFailed}. Un
 * message inexploitable lève {@link InvalidEventException} : sans nouvelle tentative, il part en
 * Dead Letter Topic {@code bank.onboarding-failures.DLT} et ne bloque jamais la partition. Un
 * événement déjà traité (même {@code eventId}) est acquitté sans effet.
 */
@Component
class OnboardingFailureConsumer {

    static final String TOPIC = "bank.onboarding-failures";
    static final String GROUP_ID = "auth-service";

    private static final Logger log = LoggerFactory.getLogger(OnboardingFailureConsumer.class);

    private final OnboardingFailureService onboardingFailureService;
    private final ObjectMapper objectMapper;

    OnboardingFailureConsumer(
            OnboardingFailureService onboardingFailureService, ObjectMapper objectMapper) {
        this.onboardingFailureService = onboardingFailureService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TOPIC, groupId = GROUP_ID)
    void consume(ConsumerRecord<String, String> record) {
        var event = parse(record);
        onboardingFailureService.handle(event.eventId(), event.sagaId(), event.userId());
    }

    private ParsedEvent parse(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            throw new InvalidEventException("message vide");
        }
        JsonNode envelope;
        try {
            envelope = objectMapper.readTree(record.value());
        } catch (JacksonException exception) {
            throw new InvalidEventException("JSON illisible");
        }
        if (!"OnboardingFailed".equals(envelope.path("eventType").asString(""))) {
            throw new InvalidEventException("type d'événement inconnu");
        }
        if (envelope.path("eventVersion").asInt(-1) != 1) {
            throw new InvalidEventException("version d'événement non gérée");
        }
        var eventId = parseUuid(envelope.path("eventId").asString(""));
        var payload = envelope.path("payload");
        var sagaId = parseUuid(payload.path("sagaId").asString(""));
        var userId = parseUuid(payload.path("userId").asString(""));
        if (eventId == null) {
            throw new InvalidEventException("eventId invalide");
        }
        if (sagaId == null) {
            throw new InvalidEventException("sagaId invalide");
        }
        if (userId == null) {
            throw new InvalidEventException("userId invalide");
        }
        return new ParsedEvent(eventId, sagaId, userId);
    }

    private static UUID parseUuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private record ParsedEvent(UUID eventId, UUID sagaId, UUID userId) {}
}
