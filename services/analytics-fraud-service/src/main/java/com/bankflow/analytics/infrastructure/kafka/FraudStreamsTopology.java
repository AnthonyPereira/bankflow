package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.config.FraudProperties;
import com.bankflow.analytics.application.fraud.model.FraudDetection;
import com.bankflow.analytics.infrastructure.kafka.exception.InvalidEventException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.Grouped;
import org.apache.kafka.streams.kstream.Materialized;
import org.apache.kafka.streams.kstream.SlidingWindows;
import org.apache.kafka.streams.state.Stores;
import org.apache.kafka.streams.state.WindowBytesStoreSupplier;
import org.apache.kafka.streams.state.WindowStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Règles fenêtrées RAPID_SUCCESSION et CUMULATIVE_AMOUNT (BF-022) : une topologie Kafka Streams lit
 * {@code bank.transactions} et {@code bank.transfers}, regroupe les opérations par client et les
 * compte sur des fenêtres glissantes en temps d'événement ({@code occurredAt}). Un dépassement part
 * vers {@link Consumer} (la persistance de l'alerte et de l'outbox). La déduplication repose sur
 * l'identifiant d'événement (un rejeu ne compte pas deux fois) et sur l'identifiant déterministe de
 * l'alerte. Un message illisible est ignoré avec un journal sans valeur : une exception dans la
 * topologie arrêterait l'application Streams.
 */
class FraudStreamsTopology {

    private static final Logger log = LoggerFactory.getLogger(FraudStreamsTopology.class);

    static final String TOPIC_TRANSACTIONS = "bank.transactions";
    static final String TOPIC_TRANSFERS = "bank.transfers";
    static final String RULE_RAPID = "RAPID_SUCCESSION";
    static final String RULE_CUMULATIVE = "CUMULATIVE_AMOUNT";

    private static final String RAPID_STORE = "fraud-rapid-succession-store";
    private static final String CUMULATIVE_STORE = "fraud-cumulative-amount-store";
    static final Duration DEFAULT_GRACE = Duration.ofMinutes(10);

    /** Types d'événements comptés et nature de l'opération pour le client concerné. */
    private static final Map<String, String> KINDS =
            Map.of(
                    "DepositCompleted", "DEPOSIT",
                    "WithdrawalCompleted", "WITHDRAWAL",
                    "TransferCompleted", "TRANSFER_OUT");

    private static final Set<String> MONEY_OUT = Set.of("WITHDRAWAL", "TRANSFER_OUT");

    private final FraudProperties properties;
    private final ObjectMapper objectMapper;
    private final Consumer<FraudDetection> sink;
    private final boolean inMemoryState;
    private final Duration grace;
    private final MeterRegistry registry;

    FraudStreamsTopology(
            FraudProperties properties,
            ObjectMapper objectMapper,
            Consumer<FraudDetection> sink,
            boolean inMemoryState) {
        this(properties, objectMapper, sink, inMemoryState, DEFAULT_GRACE);
    }

    /**
     * {@code grace} : retard toléré sur le temps de flux ; au-delà, une opération en retard est
     * ignorée par la fenêtre.
     */
    FraudStreamsTopology(
            FraudProperties properties,
            ObjectMapper objectMapper,
            Consumer<FraudDetection> sink,
            boolean inMemoryState,
            Duration grace) {
        this(properties, objectMapper, sink, inMemoryState, grace, new SimpleMeterRegistry());
    }

    FraudStreamsTopology(
            FraudProperties properties,
            ObjectMapper objectMapper,
            Consumer<FraudDetection> sink,
            boolean inMemoryState,
            Duration grace,
            MeterRegistry registry) {
        this.registry = registry;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.sink = sink;
        this.inMemoryState = inMemoryState;
        this.grace = grace;
    }

    /** Ajoute les deux règles au constructeur de topologie. */
    void build(StreamsBuilder builder) {
        var operationSerde = jsonSerde(Operation.class);
        var operations =
                builder.stream(
                                List.of(TOPIC_TRANSACTIONS, TOPIC_TRANSFERS),
                                Consumed.with(Serdes.String(), Serdes.String())
                                        .withTimestampExtractor(this::eventTime))
                        .flatMapValues(this::parse)
                        .selectKey((sourceKey, operation) -> operation.customerId());

        var rapidWindow = properties.rapidSuccession().window();
        var rapidThreshold = properties.rapidSuccession().count();
        operations
                .groupByKey(Grouped.with(Serdes.String(), operationSerde))
                .windowedBy(SlidingWindows.ofTimeDifferenceAndGrace(rapidWindow, grace))
                .aggregate(
                        Tally::empty,
                        (customerId, operation, tally) -> tally.with(operation),
                        tallyMaterialized(RAPID_STORE, rapidWindow))
                .toStream()
                .filter((windowed, tally) -> tally.count() >= rapidThreshold)
                .foreach((windowed, tally) ->
                        sink.accept(
                                new FraudDetection(
                                        UUID.fromString(windowed.key()),
                                        RULE_RAPID,
                                        "MEDIUM",
                                        tally.count()
                                                + " opérations (dépôt, retrait ou virement)"
                                                + " du même client en moins de "
                                                + describeWindow(rapidWindow)
                                                + ".",
                                        tally.latest(),
                                        rapidWindow)));

        var cumulativeWindow = properties.cumulativeAmount().window();
        var limit = properties.cumulativeAmount().limit();
        operations
                .filter((customerId, operation) ->
                        MONEY_OUT.contains(operation.kind()) && "EUR".equals(operation.currency()))
                .groupByKey(Grouped.with(Serdes.String(), operationSerde))
                .windowedBy(SlidingWindows.ofTimeDifferenceAndGrace(cumulativeWindow, grace))
                .aggregate(
                        Tally::empty,
                        (customerId, operation, tally) -> tally.with(operation),
                        tallyMaterialized(CUMULATIVE_STORE, cumulativeWindow))
                .toStream()
                .filter((windowed, tally) -> tally.total().compareTo(limit) > 0)
                .foreach((windowed, tally) ->
                        sink.accept(
                                new FraudDetection(
                                        UUID.fromString(windowed.key()),
                                        RULE_CUMULATIVE,
                                        "HIGH",
                                        "Retraits et virements du même client supérieurs à "
                                                + limit.setScale(2).toPlainString()
                                                + " EUR sur "
                                                + describeWindow(cumulativeWindow)
                                                + ".",
                                        tally.latest(),
                                        cumulativeWindow)));
    }

    /**
     * Temps d'événement : {@code occurredAt} de l'enveloppe, pour que les fenêtres suivent l'heure
     * de l'opération et non celle de l'écriture dans Kafka. Sans date lisible, on garde l'heure du
     * message.
     */
    long eventTime(ConsumerRecord<Object, Object> record, long partitionTime) {
        try {
            if (record.value() instanceof String message) {
                return EventEnvelopes.requireInstant(objectMapper.readTree(message), "occurredAt")
                        .toEpochMilli();
            }
        } catch (InvalidEventException | JacksonException | IllegalArgumentException exception) {
            invalid("occurred_at");
            log.debug("Date d'événement illisible, heure du message conservée");
        }
        return record.timestamp();
    }

    /** Une opération par événement utile ; les autres types et les messages invalides : aucune. */
    List<Operation> parse(String message) {
        if (message == null) {
            return List.of();
        }
        try {
            return operationsOf(objectMapper.readTree(message));
        } catch (InvalidEventException | JacksonException | IllegalArgumentException exception) {
            invalid("parse");
            log.warn("Message ignoré par les règles de fraude : format invalide");
            return List.of();
        }
    }

    private void invalid(String reason) {
        registry.counter("bankflow.streams.invalid.records", "reason", reason).increment();
    }

    private List<Operation> operationsOf(JsonNode envelope) {
        var eventId = EventEnvelopes.requireUuid(envelope, "eventId").toString();
        var type = EventEnvelopes.requireText(envelope, "eventType");
        var kind = KINDS.get(type);
        if (kind == null) {
            return List.of();
        }
        EventEnvelopes.requireVersionOne(envelope);
        var payload = envelope.path("payload");
        var customerField = "TransferCompleted".equals(type) ? "sourceCustomerId" : "customerId";
        var customerId = EventEnvelopes.requireUuid(payload, customerField).toString();
        var amount = new BigDecimal(EventEnvelopes.requireText(payload, "amount")).toPlainString();
        var currency = EventEnvelopes.requireText(payload, "currency");
        var occurredAt = EventEnvelopes.requireInstant(envelope, "occurredAt");
        return List.of(
                new Operation(
                        eventId, customerId, kind, amount, currency, occurredAt.toEpochMilli()));
    }

    private Materialized<String, Tally, WindowStore<Bytes, byte[]>> tallyMaterialized(
            String name, Duration window) {
        var retention = window.plus(grace);
        WindowBytesStoreSupplier supplier =
                inMemoryState
                        ? Stores.inMemoryWindowStore(name, retention, window, false)
                        : Stores.persistentWindowStore(name, retention, window, false);
        return Materialized.<String, Tally>as(supplier)
                .withKeySerde(Serdes.String())
                .withValueSerde(jsonSerde(Tally.class));
    }

    private <T> Serde<T> jsonSerde(Class<T> type) {
        return Serdes.serdeFrom(
                (topic, data) -> data == null ? null : objectMapper.writeValueAsBytes(data),
                (topic, bytes) -> bytes == null ? null : objectMapper.readValue(bytes, type));
    }

    /** Fenêtre en français pour les descriptions, par exemple « 2 minutes » ou « 24 heures ». */
    static String describeWindow(Duration window) {
        if (window.toHours() > 0) {
            return window.toHours() + " heures";
        }
        return window.toMinutes() + " minutes";
    }

    /**
     * Opération d'un client issue d'un événement bancaire ; le montant est gardé en texte exact.
     */
    record Operation(
            String eventId,
            String customerId,
            String kind,
            String amount,
            String currency,
            long occurredAtMillis) {}

    /**
     * Opérations d'une fenêtre, indexées par identifiant d'événement : un rejeu ne compte qu'une
     * fois. {@code latestMillis} est l'instant de l'opération la plus récente de la fenêtre.
     */
    record Tally(Map<String, String> amounts, long latestMillis) {

        static Tally empty() {
            return new Tally(Map.of(), 0L);
        }

        Tally with(Operation operation) {
            var copy = new HashMap<>(amounts);
            copy.put(operation.eventId(), operation.amount());
            return new Tally(copy, Math.max(latestMillis, operation.occurredAtMillis()));
        }

        int count() {
            return amounts.size();
        }

        BigDecimal total() {
            return amounts.values().stream()
                    .map(text -> new BigDecimal(text))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        Instant latest() {
            return Instant.ofEpochMilli(latestMillis);
        }
    }
}
