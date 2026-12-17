package com.bankflow.banking.infrastructure.kafka;

import com.bankflow.banking.application.welcome.WelcomeSagaService;
import com.bankflow.banking.infrastructure.kafka.exception.InvalidEventException;
import java.util.Set;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Commandes de la saga de bienvenue envoyées par le Customer Service (ADR-008, section 2.6). Un
 * message inexploitable lève {@link InvalidEventException} : sans nouvelle tentative, il part en
 * Dead Letter Topic {@code bank.onboarding-commands.DLT} et ne bloque jamais la partition. Un
 * {@code eventId} déjà traité est acquitté sans effet, et une commande reçue après l'annulation de
 * la saga ne fait rien. Si la référence du client n'est pas encore arrivée, l'exception est
 * réessayable : la commande est rejouée sans partir en DLT.
 */
@Component
class OnboardingCommandsConsumer {

    static final String TOPIC = "bank.onboarding-commands";
    static final String GROUP_ID = "banking-service";

    private static final Set<String> COMMANDS =
            Set.of("OpenWelcomeAccount", "GrantWelcomeBonus", "CancelWelcome");

    private final WelcomeSagaService welcomeSagas;
    private final ObjectMapper objectMapper;

    OnboardingCommandsConsumer(WelcomeSagaService welcomeSagas, ObjectMapper objectMapper) {
        this.welcomeSagas = welcomeSagas;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TOPIC, groupId = GROUP_ID)
    void consumeOnboardingCommand(String message) {
        var event = parseEvent(message);
        try {
            switch (event.command()) {
                case "OpenWelcomeAccount" ->
                        welcomeSagas.openWelcomeAccount(
                                event.eventId(), event.sagaId(), event.customerId());
                case "GrantWelcomeBonus" ->
                        welcomeSagas.grantWelcomeBonus(
                                event.eventId(), event.sagaId(), event.customerId());
                default ->
                        welcomeSagas.cancelWelcome(
                                event.eventId(), event.sagaId(), event.customerId());
            }
        } catch (WelcomeSagaService.InvalidWelcomeEventException exception) {
            // Saga désignée introuvable : aucune relance ne la fera apparaître, message en DLT.
            throw new InvalidEventException(exception.getMessage());
        }
    }

    private record CommandEvent(UUID eventId, String command, UUID sagaId, UUID customerId) {}

    private CommandEvent parseEvent(String message) {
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
        if (type == null || !COMMANDS.contains(type)) {
            throw new InvalidEventException("type d'événement inconnu");
        }
        if (!envelope.path("eventVersion").isInt() || envelope.get("eventVersion").asInt() != 1) {
            throw new InvalidEventException("version d'événement non gérée");
        }
        var eventId = parseUuid(readText(envelope, "eventId"), "eventId");
        var payload = envelope.path("payload");
        var sagaId = parseUuid(readText(payload, "sagaId"), "sagaId");
        var customerId = parseUuid(readText(payload, "customerId"), "customerId");
        return new CommandEvent(eventId, type, sagaId, customerId);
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
