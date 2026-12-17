package com.bankflow.notification.infrastructure.kafka;

import com.bankflow.notification.application.notification.NotificationService;
import com.bankflow.notification.application.notification.model.BankingEvent;
import com.bankflow.notification.infrastructure.kafka.exception.InvalidEventException;
import java.util.Set;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Transforme les revues de virements ({@code bank.transfer-reviews}, {@code
 * bank.transfer-outcomes}) en notifications, sur le modèle de {@link BankingEventsConsumer}. Un
 * message invalide part en Dead Letter Topic.
 */
@Component
class TransferReviewEventsConsumer {

    private static final Set<String> HANDLED_TYPES =
            Set.of("TransferReviewRequested", "TransferRejected");

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    TransferReviewEventsConsumer(
            NotificationService notificationService, ObjectMapper objectMapper) {
        this.notificationService = notificationService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = {"bank.transfer-reviews", "bank.transfer-outcomes"},
            groupId = "notification-service")
    void consumeTransferReviewEvent(String message) {
        notificationService.recordBankingEvent(parse(message));
    }

    private BankingEvent parse(String message) {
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
        var reasonCode =
                "TransferRejected".equals(type)
                        ? EventEnvelopes.requireText(payload, "reasonCode")
                        : null;
        return new BankingEvent(
                eventId,
                type,
                EventEnvelopes.requireUuid(payload, "sourceAccountId"),
                EventEnvelopes.requireText(payload, "amount"),
                EventEnvelopes.requireText(payload, "currency"),
                null,
                EventEnvelopes.requireText(payload, "performedByRole"),
                EventEnvelopes.requireUuid(payload, "sourceCustomerId"),
                null,
                false,
                reasonCode,
                optionalText(payload, "reason"));
    }

    /** Motif facultatif : absent ou JSON null, il reste nul. */
    private static String optionalText(JsonNode payload, String field) {
        var value = payload.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
