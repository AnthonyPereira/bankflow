package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.statistics.StatisticsService;
import com.bankflow.analytics.application.statistics.model.StatisticsEvent;
import com.bankflow.analytics.application.statistics.model.StatisticsEvent.StatisticRow;
import com.bankflow.analytics.infrastructure.kafka.exception.InvalidEventException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Set;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Agrège les faits bancaires ({@code bank.transactions}, {@code bank.transfers}) en statistiques
 * journalières. Un message invalide part en Dead Letter Topic.
 */
@Component
class BankingStatisticsConsumer {

    static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private static final Set<String> HANDLED_TYPES =
            Set.of(
                    "DepositCompleted",
                    "WithdrawalCompleted",
                    "TransferCompleted",
                    "OperationCompensated");

    private final StatisticsService statisticsService;
    private final ObjectMapper objectMapper;

    BankingStatisticsConsumer(StatisticsService statisticsService, ObjectMapper objectMapper) {
        this.statisticsService = statisticsService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = {"bank.transactions", "bank.transfers"},
            groupId = "analytics-fraud-service")
    void consumeBankingEvent(String message) {
        statisticsService.recordEvent(parse(message));
    }

    StatisticsEvent parse(String message) {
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
        var occurredAt = EventEnvelopes.requireInstant(envelope, "occurredAt");
        var payload = envelope.path("payload");
        var amount = requireAmount(payload);
        var currency = EventEnvelopes.requireText(payload, "currency");
        var rows = new ArrayList<StatisticRow>();
        var day = LocalDate.ofInstant(occurredAt, PARIS);
        if ("OperationCompensated".equals(type)) {
            // La déduction porte sur le jour de l'opération annulée, pas celui de la compensation
            var originalDay =
                    LocalDate.ofInstant(
                            EventEnvelopes.requireInstant(payload, "originalOccurredAt"), PARIS);
            var compensatedType = EventEnvelopes.requireText(payload, "compensatedType");
            if (!"DEPOSIT".equals(compensatedType) && !"WITHDRAWAL".equals(compensatedType)) {
                throw new InvalidEventException("Type d'opération compensée inconnu");
            }
            rows.add(
                    new StatisticRow(
                            EventEnvelopes.requireUuid(payload, "customerId"),
                            EventEnvelopes.requireUuid(payload, "accountId"),
                            currency,
                            originalDay,
                            compensatedType,
                            false,
                            amount,
                            true));
        } else if ("TransferCompleted".equals(type)) {
            var sourceCustomerId = EventEnvelopes.requireUuid(payload, "sourceCustomerId");
            var destinationCustomerId =
                    EventEnvelopes.requireUuid(payload, "destinationCustomerId");
            var internal = sourceCustomerId.equals(destinationCustomerId);
            rows.add(
                    new StatisticRow(
                            sourceCustomerId,
                            EventEnvelopes.requireUuid(payload, "sourceAccountId"),
                            currency,
                            day,
                            "TRANSFER_OUT",
                            internal,
                            amount,
                            false));
            rows.add(
                    new StatisticRow(
                            destinationCustomerId,
                            EventEnvelopes.requireUuid(payload, "destinationAccountId"),
                            currency,
                            day,
                            "TRANSFER_IN",
                            internal,
                            amount,
                            false));
        } else {
            rows.add(
                    new StatisticRow(
                            EventEnvelopes.requireUuid(payload, "customerId"),
                            EventEnvelopes.requireUuid(payload, "accountId"),
                            currency,
                            day,
                            "DepositCompleted".equals(type) ? "DEPOSIT" : "WITHDRAWAL",
                            false,
                            amount,
                            false));
        }
        return new StatisticsEvent(eventId, occurredAt, rows);
    }

    /** Montant décimal exact en texte, jamais un nombre JSON. */
    private static BigDecimal requireAmount(JsonNode payload) {
        var text = EventEnvelopes.requireText(payload, "amount");
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException exception) {
            throw new InvalidEventException("Champ amount n'est pas un montant");
        }
    }
}
