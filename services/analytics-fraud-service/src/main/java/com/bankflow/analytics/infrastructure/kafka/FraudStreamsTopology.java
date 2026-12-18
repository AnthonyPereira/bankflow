package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.config.FraudProperties;
import com.bankflow.analytics.application.fraud.model.FraudDetection;
import com.bankflow.analytics.infrastructure.kafka.exception.InvalidEventException;
import com.bankflow.analytics.infrastructure.kafka.model.Operation;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.Repartitioned;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorSupplier;
import org.apache.kafka.streams.state.StoreBuilder;
import org.apache.kafka.streams.state.Stores;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Règles fenêtrées RAPID_SUCCESSION et CUMULATIVE_AMOUNT (BF-022) : une topologie Kafka Streams lit
 * {@code bank.transactions} et {@code bank.transfers}, redistribue une fois les opérations par
 * client et les confie à {@link FraudRulesProcessor}, qui travaille en temps d'événement ({@code
 * occurredAt}) sur un magasin unique. Un dépassement part vers le puits (la persistance de l'alerte
 * et de l'outbox). Un message illisible est ignoré avec un journal sans valeur : une exception dans
 * la topologie arrêterait l'application Streams.
 */
class FraudStreamsTopology {

    private static final Logger log = LoggerFactory.getLogger(FraudStreamsTopology.class);

    static final String TOPIC_TRANSACTIONS = "bank.transactions";
    static final String TOPIC_TRANSFERS = "bank.transfers";
    static final String RULE_RAPID = "RAPID_SUCCESSION";
    static final String RULE_CUMULATIVE = "CUMULATIVE_AMOUNT";
    static final String STORE = "fraud-operations-store";
    private static final String REPARTITION = "fraud-operations";

    /** Types d'événements comptés et nature de l'opération pour le client concerné. */
    private static final Map<String, String> KINDS =
            Map.of(
                    "DepositCompleted", "DEPOSIT",
                    "WithdrawalCompleted", "WITHDRAWAL",
                    "TransferCompleted", "TRANSFER_OUT");

    private final FraudProperties properties;
    private final ObjectMapper objectMapper;
    private final Predicate<FraudDetection> sink;
    private final boolean inMemoryState;
    private final Duration grace;
    private final MeterRegistry registry;

    /**
     * {@code grace} : durée gardée au-delà de la plus grande fenêtre pour que les opérations en
     * retard retrouvent leurs voisines.
     */
    FraudStreamsTopology(
            FraudProperties properties,
            ObjectMapper objectMapper,
            Predicate<FraudDetection> sink,
            boolean inMemoryState,
            Duration grace,
            MeterRegistry registry) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.sink = sink;
        this.inMemoryState = inMemoryState;
        this.grace = grace;
        this.registry = registry;
    }

    /** Ajoute les règles au constructeur de topologie. */
    void build(StreamsBuilder builder) {
        builder.stream(
                        List.of(TOPIC_TRANSACTIONS, TOPIC_TRANSFERS),
                        Consumed.with(Serdes.String(), Serdes.String()))
                .flatMapValues(this::parse)
                .selectKey((sourceKey, operation) -> operation.customerId())
                .repartition(
                        Repartitioned.with(Serdes.String(), createJsonSerde(Operation.class))
                                .withName(REPARTITION))
                .process(createProcessorSupplier());
    }

    private ProcessorSupplier<String, Operation, Void, Void> createProcessorSupplier() {
        return new ProcessorSupplier<>() {
            @Override
            public Processor<String, Operation, Void, Void> get() {
                return new FraudRulesProcessor(properties, sink, STORE, grace);
            }

            @Override
            public Set<StoreBuilder<?>> stores() {
                var supplier =
                        inMemoryState
                                ? Stores.inMemoryKeyValueStore(STORE)
                                : Stores.persistentKeyValueStore(STORE);
                return Set.of(
                        Stores.keyValueStoreBuilder(supplier, Serdes.String(), Serdes.String()));
            }
        };
    }

    /** Une opération par événement utile ; les autres types et les messages invalides : aucune. */
    List<Operation> parse(String message) {
        if (message == null) {
            return List.of();
        }
        try {
            return extractOperations(objectMapper.readTree(message));
        } catch (InvalidEventException | JacksonException | IllegalArgumentException exception) {
            countInvalidRecord("parse");
            log.warn("Message ignoré par les règles de fraude : format invalide");
            return List.of();
        }
    }

    private void countInvalidRecord(String reason) {
        registry.counter("bankflow.streams.invalid.records", "reason", reason).increment();
    }

    private List<Operation> extractOperations(JsonNode envelope) {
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

    private <T> Serde<T> createJsonSerde(Class<T> type) {
        return Serdes.serdeFrom(
                (topic, data) -> data == null ? null : objectMapper.writeValueAsBytes(data),
                (topic, bytes) -> bytes == null ? null : objectMapper.readValue(bytes, type));
    }

    /** Fenêtre en français pour les descriptions, par exemple « 90 minutes » ou « 24 heures ». */
    static String describeWindow(Duration window) {
        long seconds = window.toSeconds();
        if (seconds % 3600 == 0) {
            return describeQuantity(seconds / 3600, "heure");
        }
        if (seconds % 60 == 0) {
            return describeQuantity(seconds / 60, "minute");
        }
        return describeQuantity(seconds, "seconde");
    }

    private static String describeQuantity(long quantity, String unit) {
        return quantity + " " + unit + (quantity > 1 ? "s" : "");
    }
}
