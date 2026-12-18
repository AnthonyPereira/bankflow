package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.infrastructure.kafka.exception.InvalidEventException;
import com.bankflow.analytics.infrastructure.kafka.model.DailyOperation;
import com.bankflow.analytics.infrastructure.kafka.model.DailyVolume;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.Grouped;
import org.apache.kafka.streams.kstream.Materialized;
import org.apache.kafka.streams.state.KeyValueBytesStoreSupplier;
import org.apache.kafka.streams.state.Stores;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Statistiques du jour en temps réel (BF-022-04, ADR-011) : une topologie Kafka Streams séparée du
 * calcul de fraude agrège en KTable, par jour UTC et par devise, le nombre d'opérations et le
 * volume des montants (texte exact, jamais double) depuis {@code bank.transactions} et {@code
 * bank.transfers}. Aucune donnée client n'est lue ni conservée : les agrégats couvrent toute la
 * banque. Un message illisible est ignoré, comme pour les règles de fraude ; un événement rejoué
 * n'est compté qu'une seule fois ({@link StatisticsEventDeduplicator}).
 */
public class StatisticsStreamsTopology {

    private static final Logger log = LoggerFactory.getLogger(StatisticsStreamsTopology.class);

    static final String TOPIC_TRANSACTIONS = FraudStreamsTopology.TOPIC_TRANSACTIONS;
    static final String TOPIC_TRANSFERS = FraudStreamsTopology.TOPIC_TRANSFERS;
    public static final String STORE = "statistics-live-store";
    static final String SEEN_STORE = "statistics-seen-events";

    /** Types d'événements comptés, une seule fois par opération (le virement émis). */
    private static final Map<String, String> KINDS =
            Map.of(
                    "DepositCompleted", "DEPOSIT",
                    "WithdrawalCompleted", "WITHDRAWAL",
                    "TransferCompleted", "TRANSFER_OUT");

    private final ObjectMapper objectMapper;
    private final boolean inMemoryState;
    private final MeterRegistry registry;

    StatisticsStreamsTopology(
            ObjectMapper objectMapper, boolean inMemoryState, MeterRegistry registry) {
        this.objectMapper = objectMapper;
        this.inMemoryState = inMemoryState;
        this.registry = registry;
    }

    /** Ajoute l'agrégation du jour au constructeur de topologie. */
    void build(StreamsBuilder builder) {
        builder.stream(
                        List.of(TOPIC_TRANSACTIONS, TOPIC_TRANSFERS),
                        Consumed.with(Serdes.String(), Serdes.String()))
                .flatMapValues(this::parse)
                .process(
                        new StatisticsEventDeduplicator.Supplier(SEEN_STORE, inMemoryState),
                        SEEN_STORE)
                .groupByKey(Grouped.with(Serdes.String(), createJsonSerde(DailyOperation.class)))
                .aggregate(
                        DailyVolume::createEmpty,
                        (key, operation, volume) -> volume.add(operation.amount()),
                        Materialized.<String, DailyVolume>as(createStoreSupplier())
                                .withKeySerde(Serdes.String())
                                .withValueSerde(createJsonSerde(DailyVolume.class)));
    }

    private KeyValueBytesStoreSupplier createStoreSupplier() {
        return inMemoryState
                ? Stores.inMemoryKeyValueStore(STORE)
                : Stores.persistentKeyValueStore(STORE);
    }

    /** Une opération par événement utile ; les autres types et les messages invalides : aucune. */
    List<DailyOperation> parse(String message) {
        if (message == null) {
            return List.of();
        }
        try {
            return extractOperations(objectMapper.readTree(message));
        } catch (InvalidEventException | JacksonException | IllegalArgumentException exception) {
            registry.counter("bankflow.streams.invalid.records", "reason", "parse").increment();
            log.warn("Message ignoré par les statistiques du jour : format invalide");
            return List.of();
        }
    }

    private List<DailyOperation> extractOperations(JsonNode envelope) {
        var eventId = EventEnvelopes.requireUuid(envelope, "eventId").toString();
        var type = EventEnvelopes.requireText(envelope, "eventType");
        var kind = KINDS.get(type);
        if (kind == null) {
            return List.of();
        }
        EventEnvelopes.requireVersionOne(envelope);
        var payload = envelope.path("payload");
        var amount = new BigDecimal(EventEnvelopes.requireText(payload, "amount")).toPlainString();
        var currency = EventEnvelopes.requireText(payload, "currency");
        var occurredAt = EventEnvelopes.requireInstant(envelope, "occurredAt");
        return List.of(
                new DailyOperation(
                        eventId,
                        occurredAt.atZone(ZoneOffset.UTC).toLocalDate().toString(),
                        kind,
                        currency,
                        amount,
                        occurredAt.toEpochMilli()));
    }

    private <T> Serde<T> createJsonSerde(Class<T> type) {
        return Serdes.serdeFrom(
                (topic, data) -> data == null ? null : objectMapper.writeValueAsBytes(data),
                (topic, bytes) -> bytes == null ? null : objectMapper.readValue(bytes, type));
    }
}
