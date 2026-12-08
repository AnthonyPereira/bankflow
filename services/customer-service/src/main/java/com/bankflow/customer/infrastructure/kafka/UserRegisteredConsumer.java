package com.bankflow.customer.infrastructure.kafka;

import com.bankflow.customer.application.customer.CustomerRegistrationService;
import com.bankflow.customer.domain.customer.Customer;
import com.bankflow.customer.infrastructure.kafka.exception.InvalidEventException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Crée les clients à partir de {@code UserRegistered}. Un message inexploitable lève {@link
 * InvalidEventException} : sans nouvelle tentative, il part en Dead Letter Topic {@code
 * bank.users.DLT} et ne bloque jamais la partition. Un événement déjà traité (même {@code eventId})
 * est acquitté sans effet.
 */
@Component
class UserRegisteredConsumer {

    static final String TOPIC = "bank.users";
    static final String GROUP_ID = "customer-service";

    private static final int MAX_EMAIL_LENGTH = 254;
    private static final Logger log = LoggerFactory.getLogger(UserRegisteredConsumer.class);

    private final CustomerRegistrationService registrationService;
    private final ObjectMapper objectMapper;

    UserRegisteredConsumer(
            CustomerRegistrationService registrationService, ObjectMapper objectMapper) {
        this.registrationService = registrationService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TOPIC, groupId = GROUP_ID)
    void consume(ConsumerRecord<String, String> record) {
        var event = parse(record);
        if (event.admin()) {
            // Un administrateur n'a jamais de dossier client : rien à créer ni à publier
            log.info("UserRegistered ignoré (compte administrateur)");
            return;
        }
        try {
            registrationService.registerUser(
                    event.eventId(), event.userId(), event.email(), event.demo());
        } catch (DataIntegrityViolationException concurrentInsert) {
            // Un message concurrent a créé le client : la contrainte d'unicité a tranché, on rejoue
            // pour traiter ce message comme un client existant.
            registrationService.registerUser(
                    event.eventId(), event.userId(), event.email(), event.demo());
        }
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
        if (!"UserRegistered".equals(envelope.path("eventType").asString(""))) {
            throw new InvalidEventException("type d'événement inconnu");
        }
        if (envelope.path("eventVersion").asInt(-1) != 1) {
            throw new InvalidEventException("version d'événement non gérée");
        }
        var eventId = parseUuid(envelope.path("eventId").asString(""));
        var payload = envelope.path("payload");
        var userId = parseUuid(payload.path("userId").asString(""));
        var email = payload.path("email").asString("").strip();
        var demo = payload.path("demo");
        if (eventId == null) {
            throw new InvalidEventException("eventId invalide");
        }
        if (userId == null) {
            throw new InvalidEventException("userId invalide");
        }
        if (email.isEmpty() || email.length() > MAX_EMAIL_LENGTH) {
            throw new InvalidEventException("email invalide");
        }
        if (!demo.isMissingNode() && !demo.isNull() && !demo.isBoolean()) {
            throw new InvalidEventException("demo invalide");
        }
        var admin = "ROLE_ADMIN".equals(payload.path("role").asString(""));
        return new ParsedEvent(
                eventId, userId, Customer.normalizeEmail(email), demo.asBoolean(false), admin);
    }

    private static UUID parseUuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private record ParsedEvent(
            UUID eventId, UUID userId, String email, boolean demo, boolean admin) {}
}
