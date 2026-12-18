package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.infrastructure.kafka.model.DailyOperation;
import java.time.Duration;
import java.util.Set;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.processor.PunctuationType;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.ProcessorSupplier;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.StoreBuilder;
import org.apache.kafka.streams.state.Stores;

/**
 * Déduplication par {@code eventId}, sur le modèle de la topologie de fraude : un événement rejoué
 * n'est compté qu'une seule fois. La marque est gardée quelques jours (rétention bornée, purge par
 * ponctuation) ; la clé de sortie est {@code jour|devise}, prête pour l'agrégation en KTable.
 */
class StatisticsEventDeduplicator
        implements Processor<String, DailyOperation, String, DailyOperation> {

    static final Duration PURGE_INTERVAL = Duration.ofMinutes(10);
    static final Duration RETENTION = Duration.ofDays(7);

    private final String storeName;

    private KeyValueStore<String, String> store;
    private ProcessorContext<String, DailyOperation> context;
    private long latestSeen;

    StatisticsEventDeduplicator(String storeName) {
        this.storeName = storeName;
    }

    @Override
    public void init(ProcessorContext<String, DailyOperation> processorContext) {
        context = processorContext;
        store = context.getStateStore(storeName);
        context.schedule(
                PURGE_INTERVAL, PunctuationType.WALL_CLOCK_TIME, timestamp -> purgeOldEntries());
    }

    @Override
    public void process(Record<String, DailyOperation> record) {
        var operation = record.value();
        if (store.get(operation.eventId()) != null) {
            return;
        }
        store.put(operation.eventId(), Long.toString(operation.occurredAtMillis()));
        latestSeen = Math.max(latestSeen, operation.occurredAtMillis());
        context.forward(
                record.withKey(operation.day() + "|" + operation.currency()).withValue(operation));
    }

    /**
     * Les marques plus vieilles que la rétention, relative au dernier événement vu, sont oubliées.
     */
    private void purgeOldEntries() {
        try (var entries = store.all()) {
            entries.forEachRemaining(entry -> {
                if (Long.parseLong(entry.value) < latestSeen - RETENTION.toMillis()) {
                    store.delete(entry.key);
                }
            });
        }
    }

    /** Fournit le processeur et son magasin de marques, persistant ou en mémoire. */
    static final class Supplier
            implements ProcessorSupplier<String, DailyOperation, String, DailyOperation> {

        private final String storeName;
        private final boolean inMemoryState;

        Supplier(String storeName, boolean inMemoryState) {
            this.storeName = storeName;
            this.inMemoryState = inMemoryState;
        }

        @Override
        public Processor<String, DailyOperation, String, DailyOperation> get() {
            return new StatisticsEventDeduplicator(storeName);
        }

        @Override
        public Set<StoreBuilder<?>> stores() {
            var stateStore =
                    inMemoryState
                            ? Stores.inMemoryKeyValueStore(storeName)
                            : Stores.persistentKeyValueStore(storeName);
            return Set.of(
                    Stores.keyValueStoreBuilder(stateStore, Serdes.String(), Serdes.String()));
        }
    }
}
