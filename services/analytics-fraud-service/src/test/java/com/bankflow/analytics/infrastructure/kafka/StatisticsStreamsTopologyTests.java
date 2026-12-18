package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.infrastructure.kafka.model.DailyVolume;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Topologie des statistiques du jour (BF-022-04) sans Kafka réel : {@link TopologyTestDriver}
 * rejoue les événements et le magasin matérialisé est lu directement, clé {@code jour|devise}.
 */
class StatisticsStreamsTopologyTests {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
    private static final String DAY = "2026-12-01";

    @Test
    void lesOperationsEtLesVolumesSontAgregesParDevise() {
        try (var harness = new Harness()) {
            harness.transactions.pipeInput(deposit(UUID.randomUUID(), "100.00", "EUR", T0));
            harness.transactions.pipeInput(
                    withdrawal(UUID.randomUUID(), "30.50", "EUR", T0.plusSeconds(60)));
            harness.transfers.pipeInput(
                    transfer(UUID.randomUUID(), "20.50", "EUR", T0.plusSeconds(120)));
            harness.transactions.pipeInput(deposit(UUID.randomUUID(), "5.00", "USD", T0));

            assertThat(harness.volume(DAY, "EUR")).isEqualTo(new DailyVolume(3, "151.00"));
            assertThat(harness.volume(DAY, "USD")).isEqualTo(new DailyVolume(1, "5.00"));
        }
    }

    @Test
    void lesMontantsSontAdditionnesEnTexteExactJamaisEnDouble() {
        try (var harness = new Harness()) {
            harness.transactions.pipeInput(deposit(UUID.randomUUID(), "0.10", "EUR", T0));
            harness.transactions.pipeInput(
                    deposit(UUID.randomUUID(), "0.20", "EUR", T0.plusSeconds(1)));

            // 0.10 + 0.20 en double donnerait 0.30000000000000004
            var volume = harness.volume(DAY, "EUR");
            assertThat(volume.totalAmount()).isEqualTo("0.30");
            assertThat(new BigDecimal(volume.totalAmount())).isEqualTo(new BigDecimal("0.30"));
        }
    }

    @Test
    void unEvenementRejoueNeCompteQuUneFois() {
        var replayed = deposit(UUID.randomUUID(), "10.00", "EUR", T0);
        try (var harness = new Harness()) {
            harness.transactions.pipeInput(replayed);
            harness.transactions.pipeInput(replayed);
            harness.transactions.pipeInput(replayed);

            assertThat(harness.volume(DAY, "EUR")).isEqualTo(new DailyVolume(1, "10.00"));
        }
    }

    @Test
    void unVirementEmisEstCompteUneSeuleFois() {
        try (var harness = new Harness()) {
            // Le même virement vu dans les deux topics : une seule opération
            var event = transfer(UUID.randomUUID(), "10.00", "EUR", T0);
            harness.transfers.pipeInput(event);
            harness.transactions.pipeInput(event);

            assertThat(harness.volume(DAY, "EUR")).isEqualTo(new DailyVolume(1, "10.00"));
        }
    }

    @Test
    void lesJoursUtcSontAgregesSeparement() {
        try (var harness = new Harness()) {
            harness.transactions.pipeInput(deposit(UUID.randomUUID(), "10.00", "EUR", T0));
            harness.transactions.pipeInput(
                    deposit(UUID.randomUUID(), "10.00", "EUR", T0.plus(Duration.ofHours(15))));

            assertThat(harness.volume(DAY, "EUR")).isEqualTo(new DailyVolume(1, "10.00"));
            assertThat(harness.volume("2026-12-02", "EUR")).isEqualTo(new DailyVolume(1, "10.00"));
        }
    }

    @Test
    void lesMessagesIllisiblesEtLesTypesNonGeresSontIgnores() {
        var compensation =
                """
                {"eventId":"%s","eventType":"OperationCompensated","eventVersion":1,\
                "occurredAt":"%s","payload":{}}\
                """
                        .formatted(UUID.randomUUID(), T0);
        try (var harness = new Harness()) {
            harness.transactions.pipeInput("not-json");
            harness.transactions.pipeInput("{\"eventId\":\"pas-un-uuid\"}");
            harness.transactions.pipeInput(compensation);

            assertThat(harness.store().approximateNumEntries()).isEqualTo(0);
        }
    }

    /** Topologie branchée sur un pilote de test, état en mémoire. */
    private static final class Harness implements AutoCloseable {

        final TopologyTestDriver driver;
        final TestInputTopic<String, String> transactions;
        final TestInputTopic<String, String> transfers;

        Harness() {
            var builder = new StreamsBuilder();
            new StatisticsStreamsTopology(
                            JsonMapper.builder().build(), true, new SimpleMeterRegistry())
                    .build(builder);
            var config = new Properties();
            config.put(StreamsConfig.APPLICATION_ID_CONFIG, "analytics-stats-streams-test");
            config.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:9092");
            driver = new TopologyTestDriver(builder.build(), config);
            transactions =
                    driver.createInputTopic(
                            StatisticsStreamsTopology.TOPIC_TRANSACTIONS,
                            new StringSerializer(),
                            new StringSerializer());
            transfers =
                    driver.createInputTopic(
                            StatisticsStreamsTopology.TOPIC_TRANSFERS,
                            new StringSerializer(),
                            new StringSerializer());
        }

        KeyValueStore<String, DailyVolume> store() {
            return driver.getKeyValueStore(StatisticsStreamsTopology.STORE);
        }

        /** Volume agrégé pour ce jour et cette devise, ou vide. */
        DailyVolume volume(String day, String currency) {
            var value = store().get(day + "|" + currency);
            return value == null ? DailyVolume.createEmpty() : value;
        }

        @Override
        public void close() {
            driver.close();
        }
    }

    private static String deposit(
            UUID eventId, String amount, String currency, Instant occurredAt) {
        return banking(eventId, "DepositCompleted", amount, currency, occurredAt);
    }

    private static String withdrawal(
            UUID eventId, String amount, String currency, Instant occurredAt) {
        return banking(eventId, "WithdrawalCompleted", amount, currency, occurredAt);
    }

    private static String banking(
            UUID eventId, String type, String amount, String currency, Instant occurredAt) {
        return """
        {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"%s",\
        "producer":"banking-service","payload":{"transactionId":"%s","accountId":"%s",\
        "customerId":"%s","amount":"%s","currency":"%s","balanceAfter":"0.00",\
        "performedByRole":"CLIENT"}}\
        """
                .formatted(
                        eventId,
                        type,
                        occurredAt,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        amount,
                        currency);
    }

    private static String transfer(
            UUID eventId, String amount, String currency, Instant occurredAt) {
        return """
        {"eventId":"%s","eventType":"TransferCompleted","eventVersion":1,"occurredAt":"%s",\
        "producer":"banking-service","payload":{"transferId":"%s","sourceAccountId":"%s",\
        "sourceCustomerId":"%s","destinationAccountId":"%s","destinationCustomerId":"%s",\
        "amount":"%s","currency":"%s","performedByRole":"CLIENT"}}\
        """
                .formatted(
                        eventId,
                        occurredAt,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        amount,
                        currency);
    }
}
