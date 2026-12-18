package com.bankflow.notification.infrastructure.kafka;

import com.bankflow.notification.application.notification.NotificationService;
import com.bankflow.notification.application.notification.model.FraudAlert;
import com.bankflow.notification.infrastructure.kafka.exception.InvalidEventException;
import java.util.Set;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Transforme les alertes de fraude ({@code bank.fraud-alerts}) en notifications pour le client et
 * les administrateurs. Un message invalide part en Dead Letter Topic.
 */
@Component
class FraudAlertsConsumer {

    private static final Set<String> RULE_CODES =
            Set.of("HIGH_AMOUNT", "RAPID_SUCCESSION", "CUMULATIVE_AMOUNT");

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    FraudAlertsConsumer(NotificationService notificationService, ObjectMapper objectMapper) {
        this.notificationService = notificationService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "bank.fraud-alerts", groupId = "notification-service")
    void consumeFraudAlert(String message) {
        notificationService.recordFraudAlert(parse(message));
    }

    private FraudAlert parse(String message) {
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
        if (!"FraudAlertDetected".equals(type)) {
            throw new InvalidEventException("Type d'événement inconnu");
        }
        EventEnvelopes.requireVersionOne(envelope);
        var payload = envelope.path("payload");
        // alertId et severity font partie du contrat mais ne servent pas aux notifications
        EventEnvelopes.requireUuid(payload, "alertId");
        var severity = EventEnvelopes.requireText(payload, "severity");
        if (!"MEDIUM".equals(severity) && !"HIGH".equals(severity)) {
            throw new InvalidEventException("Gravité inconnue");
        }
        var ruleCode = EventEnvelopes.requireText(payload, "ruleCode");
        if (!RULE_CODES.contains(ruleCode)) {
            throw new InvalidEventException("Code de règle inconnu");
        }
        return new FraudAlert(
                EventEnvelopes.requireUuid(envelope, "eventId"),
                EventEnvelopes.requireUuid(payload, "customerId"),
                ruleCode,
                EventEnvelopes.requireText(payload, "description"));
    }
}
