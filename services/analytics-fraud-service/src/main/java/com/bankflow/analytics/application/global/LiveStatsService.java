package com.bankflow.analytics.application.global;

import com.bankflow.analytics.api.global.dto.LiveStatsResponse;
import com.bankflow.analytics.api.global.dto.LiveStatsResponse.Volume;
import com.bankflow.analytics.application.global.exception.StatsStoreNotReadyException;
import com.bankflow.analytics.infrastructure.kafka.StatisticsStreamsTopology;
import com.bankflow.analytics.infrastructure.kafka.model.DailyVolume;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StoreQueryParameters;
import org.apache.kafka.streams.errors.InvalidStateStoreException;
import org.apache.kafka.streams.state.QueryableStoreTypes;
import org.apache.kafka.streams.state.ReadOnlyKeyValueStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.config.StreamsBuilderFactoryBean;
import org.springframework.stereotype.Service;

/**
 * Statistiques du jour courant, lues par requête interactive dans le magasin de la topologie
 * Streams (BF-022-04). Les agrégats couvrent toute la banque et ne portent aucune donnée client :
 * un administrateur restreint à la démonstration ne voit donc rien, conformément à la règle de
 * {@code /analytics/global} (les données hors démonstration ne sortent jamais pour son jeton).
 */
@Service
public class LiveStatsService {

    private final StreamsBuilderFactoryBean statsFactory;
    private final Clock clock;

    LiveStatsService(
            @Qualifier("statsStreamsFactory") StreamsBuilderFactoryBean statsFactory, Clock clock) {
        this.statsFactory = statsFactory;
        this.clock = clock;
    }

    /** Agrégats du jour courant par devise ; 503 tant que le magasin n'est pas prêt. */
    public LiveStatsResponse getLiveStats(boolean demoOnly) {
        var day = LocalDate.now(clock).toString();
        if (demoOnly) {
            return LiveStatsResponse.createEmpty(day);
        }
        var volumes = new ArrayList<Volume>();
        try {
            var store = getStore();
            try (var entries = store.prefixScan(day + "|", createStringSerializer())) {
                entries.forEachRemaining(entry -> {
                    var currency = ((String) entry.key).substring(day.length() + 1);
                    var volume = (DailyVolume) entry.value;
                    volumes.add(
                            new Volume(
                                    currency,
                                    volume.operations(),
                                    new BigDecimal(volume.totalAmount())
                                            .setScale(2)
                                            .toPlainString()));
                });
            }
        } catch (InvalidStateStoreException | IllegalStateException exception) {
            throw new StatsStoreNotReadyException();
        }
        volumes.sort(java.util.Comparator.comparing(Volume::currency));
        return new LiveStatsResponse(day, volumes);
    }

    private static Serializer<String> createStringSerializer() {
        return Serdes.String().serializer();
    }

    private ReadOnlyKeyValueStore<String, DailyVolume> getStore() {
        var streams = statsFactory.getKafkaStreams();
        if (streams == null || streams.state() != KafkaStreams.State.RUNNING) {
            throw new StatsStoreNotReadyException();
        }
        return streams.store(
                StoreQueryParameters.fromNameAndType(
                                StatisticsStreamsTopology.STORE,
                                QueryableStoreTypes.<String, DailyVolume>keyValueStore())
                        .enableStaleStores());
    }
}
