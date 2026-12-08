package com.bankflow.banking.infrastructure.kafka;

import com.bankflow.banking.application.customer.CustomerRefSynchronizer;
import com.bankflow.banking.domain.customer.CustomerStatus;
import com.bankflow.banking.infrastructure.kafka.exception.InvalidEventException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tient {@code customer_refs} à jour à partir de {@code CustomerCreated} et {@code
 * CustomerUpdated}. Un message inexploitable lève {@link InvalidEventException} : sans nouvelle
 * tentative, il part en Dead Letter Topic {@code bank.customers.DLT} et ne bloque jamais la
 * partition. Un événement déjà traité (même {@code eventId}) est acquitté sans effet.
 */
@Component
class CustomerEventsConsumer {

    static final String TOPIC = "bank.customers";
    static final String GROUP_ID = "banking-service";

    private static final Set<String> HANDLED_TYPES = Set.of("CustomerCreated", "CustomerUpdated");
    private static final int MAX_EMAIL_LENGTH = 254;

    private final CustomerRefSynchronizer synchronizer;
    private final ObjectMapper objectMapper;

    CustomerEventsConsumer(CustomerRefSynchronizer synchronizer, ObjectMapper objectMapper) {
        this.synchronizer = synchronizer;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TOPIC, groupId = GROUP_ID)
    void consumeCustomerEvent(String message) {
        var event = parseEvent(message);
        synchronizer.syncCustomer(
                event.eventId(),
                event.customerId(),
                event.userId(),
                event.email(),
                event.status(),
                event.demo(),
                event.occurredAt());
    }

    private CustomerEvent parseEvent(String message) {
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
        if (type == null || !HANDLED_TYPES.contains(type)) {
            throw new InvalidEventException("type d'événement inconnu");
        }
        if (!envelope.path("eventVersion").isInt() || envelope.get("eventVersion").asInt() != 1) {
            throw new InvalidEventException("version d'événement non gérée");
        }
        var eventId = parseUuid(readText(envelope, "eventId"), "eventId");
        return buildEvent(eventId, envelope.path("payload"), readOccurredAt(envelope));
    }

    private CustomerEvent buildEvent(UUID eventId, JsonNode payload, Instant occurredAt) {
        var customerId = parseUuid(readText(payload, "customerId"), "customerId");
        var userId = parseUuid(readText(payload, "userId"), "userId");
        var email = readText(payload, "email");
        var status = readText(payload, "status");
        if (email == null || email.isBlank() || email.length() > MAX_EMAIL_LENGTH) {
            throw new InvalidEventException("email invalide");
        }
        if (status == null) {
            throw new InvalidEventException("status absent");
        }
        try {
            return new CustomerEvent(
                    eventId,
                    customerId,
                    userId,
                    email,
                    CustomerStatus.valueOf(status),
                    readDemo(payload),
                    occurredAt);
        } catch (IllegalArgumentException exception) {
            throw new InvalidEventException("status invalide");
        }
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

    /** Date de l'état publié, tronquée à la microseconde comme PostgreSQL. */
    private static Instant readOccurredAt(JsonNode envelope) {
        var text = readText(envelope, "occurredAt");
        if (text == null) {
            throw new InvalidEventException("occurredAt absent");
        }
        try {
            return Instant.parse(text).truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeException exception) {
            throw new InvalidEventException("occurredAt invalide");
        }
    }

    /** Champ facultatif : absent ou non booléen, il vaut nul et la valeur connue est gardée. */
    private static Boolean readDemo(JsonNode payload) {
        var value = payload.path("demo");
        return value.isBoolean() ? value.asBoolean() : null;
    }

    private static String readText(JsonNode node, String field) {
        var value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private record CustomerEvent(
            UUID eventId,
            UUID customerId,
            UUID userId,
            String email,
            CustomerStatus status,
            Boolean demo,
            Instant occurredAt) {}
}
