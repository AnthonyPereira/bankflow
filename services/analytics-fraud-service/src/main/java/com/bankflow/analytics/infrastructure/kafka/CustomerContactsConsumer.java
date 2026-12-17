package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.contact.CustomerContactSynchronizer;
import com.bankflow.analytics.infrastructure.kafka.exception.InvalidEventException;
import java.util.Set;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tient {@code customer_contacts} à jour à partir de {@code CustomerCreated} et {@code
 * CustomerUpdated}. Un message invalide part en Dead Letter Topic.
 */
@Component
class CustomerContactsConsumer {

    static final String TOPIC = "bank.customers";

    private static final Set<String> HANDLED_TYPES = Set.of("CustomerCreated", "CustomerUpdated");

    private final CustomerContactSynchronizer synchronizer;
    private final ObjectMapper objectMapper;

    CustomerContactsConsumer(CustomerContactSynchronizer synchronizer, ObjectMapper objectMapper) {
        this.synchronizer = synchronizer;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TOPIC, groupId = "analytics-fraud-service")
    void consumeCustomerEvent(String message) {
        if (message == null) {
            throw new InvalidEventException("Message illisible");
        }
        JsonNode envelope;
        try {
            envelope = objectMapper.readTree(message);
        } catch (JacksonException exception) {
            throw new InvalidEventException("Message illisible");
        }
        var type = EventEnvelopes.requireText(envelope, "eventType");
        if (!HANDLED_TYPES.contains(type)) {
            throw new InvalidEventException("Type d'événement inconnu");
        }
        EventEnvelopes.requireVersionOne(envelope);
        var occurredAt = EventEnvelopes.requireInstant(envelope, "occurredAt");
        var payload = envelope.path("payload");
        var customerId = EventEnvelopes.requireUuid(payload, "customerId");
        var userId = EventEnvelopes.requireUuid(payload, "userId");
        synchronizer.syncContact(customerId, userId, occurredAt);
        var demo = payload.path("demo");
        if (demo.isBoolean()) {
            synchronizer.markDemo(customerId, demo.asBoolean());
        }
    }
}
