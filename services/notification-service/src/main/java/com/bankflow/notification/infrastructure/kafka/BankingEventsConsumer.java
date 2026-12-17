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
 * Transforme les faits bancaires ({@code bank.transactions}, {@code bank.transfers}) en
 * notifications. Un message invalide part en Dead Letter Topic.
 */
@Component
class BankingEventsConsumer {

    private static final Set<String> HANDLED_TYPES =
            Set.of(
                    "DepositCompleted",
                    "WithdrawalCompleted",
                    "TransferCompleted",
                    "TransferReviewRequested",
                    "TransferRejected");

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    BankingEventsConsumer(NotificationService notificationService, ObjectMapper objectMapper) {
        this.notificationService = notificationService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = {
                "bank.transactions",
                "bank.transfers",
                "bank.transfer-reviews",
                "bank.transfer-outcomes"
            },
            groupId = "notification-service")
    void consumeBankingEvent(String message) {
        var event = parse(message);
        if (event != null) {
            notificationService.recordBankingEvent(event);
        }
    }

    /** Renvoie null pour un événement connu qui ne donne pas lieu à une notification. */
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
        if ("OperationCompensated".equals(type)) {
            // Annulation d'un dépôt ou d'un retrait : aucune notification
            return null;
        }
        if (!HANDLED_TYPES.contains(type)) {
            throw new InvalidEventException("Type d'événement inconnu");
        }
        EventEnvelopes.requireVersionOne(envelope);
        var payload = envelope.path("payload");
        var amount = EventEnvelopes.requireText(payload, "amount");
        var currency = EventEnvelopes.requireText(payload, "currency");
        var role = EventEnvelopes.requireText(payload, "performedByRole");
        if ("TransferReviewRequested".equals(type) || "TransferRejected".equals(type)) {
            var reason = payload.path("reason");
            return new BankingEvent(
                    eventId,
                    type,
                    EventEnvelopes.requireUuid(payload, "sourceAccountId"),
                    amount,
                    currency,
                    null,
                    role,
                    EventEnvelopes.requireUuid(payload, "sourceCustomerId"),
                    null,
                    false,
                    "TransferRejected".equals(type)
                            ? EventEnvelopes.requireText(payload, "reasonCode")
                            : null,
                    reason.isString() && !reason.asString().isBlank() ? reason.asString() : null);
        }
        if ("TransferCompleted".equals(type)) {
            return new BankingEvent(
                    eventId,
                    type,
                    EventEnvelopes.requireUuid(payload, "sourceAccountId"),
                    amount,
                    currency,
                    null,
                    role,
                    EventEnvelopes.requireUuid(payload, "sourceCustomerId"),
                    EventEnvelopes.requireUuid(payload, "destinationCustomerId"),
                    payload.path("reviewed").asBoolean(false),
                    null,
                    null);
        }
        return new BankingEvent(
                eventId,
                type,
                EventEnvelopes.requireUuid(payload, "accountId"),
                amount,
                currency,
                EventEnvelopes.requireText(payload, "balanceAfter"),
                role,
                EventEnvelopes.requireUuid(payload, "customerId"),
                null);
    }
}
