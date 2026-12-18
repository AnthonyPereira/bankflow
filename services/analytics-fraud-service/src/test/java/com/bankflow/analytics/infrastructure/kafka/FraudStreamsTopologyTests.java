package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import com.bankflow.analytics.application.fraud.config.FraudProperties;
import com.bankflow.analytics.application.fraud.model.FraudDetection;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Topologie des règles fenêtrées (BF-022) sans Kafka réel : {@link TopologyTestDriver} rejoue les
 * événements avec leur heure d'occurrence. Une détection est comparée par son identifiant d'alerte,
 * donc un rejeu compte pour une seule alerte.
 */
class FraudStreamsTopologyTests {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
    private static final String RAPID = FraudStreamsTopology.RULE_RAPID;
    private static final String CUMULATIVE = FraudStreamsTopology.RULE_CUMULATIVE;

    private static final FraudProperties PROPERTIES =
            new FraudProperties(
                    new FraudProperties.RapidSuccession(5, Duration.ofMinutes(2)),
                    new FraudProperties.CumulativeAmount(
                            new BigDecimal("10000.00"), Duration.ofHours(24)));

    @Test
    void cinqOperationsDontLaDerniereExactementALaBorneDeDeuxMinutesDeclenchent() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var seconds : new int[] {0, 30, 60, 90}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(), customer, account, "10.00", "EUR", T0, seconds));
            }
            // La fenêtre est fermée : 120 s après la première opération déclenche encore
            harness.transactions.pipeInput(
                    withdrawalAt(
                            UUID.randomUUID(),
                            customer,
                            account,
                            "10.00",
                            "EUR",
                            T0.plusSeconds(120)));
            assertThat(harness.alertIds(RAPID, customer)).hasSize(1);
        }
    }

    @Test
    void cinqOperationsDontLaDerniereUneMillisecondeApresLaBorneNeDeclenchentPas() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var seconds : new int[] {0, 30, 60, 90}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(), customer, account, "10.00", "EUR", T0, seconds));
            }
            harness.transactions.pipeInput(
                    withdrawalAt(
                            UUID.randomUUID(),
                            customer,
                            account,
                            "10.00",
                            "EUR",
                            T0.plusSeconds(120).plusMillis(1)));
            assertThat(harness.alertIds(RAPID, customer)).isEmpty();
        }
    }

    @Test
    void unCumulAtteintExactementALaBorneDesVingtQuatreHeuresDeclenche() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var hours : new int[] {0, 1, 2, 3}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(),
                                customer,
                                account,
                                "2500.00",
                                "EUR",
                                T0,
                                hours * 3600));
            }
            // La cinquième opération tombe exactement 24 h après la première : la fenêtre fermée
            // [T0, T0+24h] les contient toutes
            harness.transactions.pipeInput(
                    withdrawalAt(
                            UUID.randomUUID(),
                            customer,
                            account,
                            "2500.00",
                            "EUR",
                            T0.plus(Duration.ofHours(24))));
            assertThat(harness.alertIds(CUMULATIVE, customer)).hasSize(1);
        }
    }

    @Test
    void unCumulUneMillisecondeApresVingtQuatreHeuresNeDeclenchePas() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var hours : new int[] {0, 1, 2, 3}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(),
                                customer,
                                account,
                                "2500.00",
                                "EUR",
                                T0,
                                hours * 3600));
            }
            // La fenêtre [T0+1ms, T0+24h+1ms] ne contient plus la première opération
            harness.transactions.pipeInput(
                    withdrawalAt(
                            UUID.randomUUID(),
                            customer,
                            account,
                            "2500.00",
                            "EUR",
                            T0.plus(Duration.ofHours(24)).plusMillis(1)));
            assertThat(harness.alertIds(CUMULATIVE, customer)).isEmpty();
        }
    }

    @Test
    void unRetraitDe10000EurEtUnCentimeADeclencheLeCumulLuiSeul() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            // Le plafond exact ne déclenche pas : il faut le dépasser
            harness.transactions.pipeInput(
                    withdrawalAt(UUID.randomUUID(), customer, account, "10000.00", "EUR", T0));
            assertThat(harness.alertIds(CUMULATIVE, customer)).isEmpty();
            harness.transactions.pipeInput(
                    withdrawalAt(
                            UUID.randomUUID(),
                            customer,
                            account,
                            "10000.01",
                            "EUR",
                            T0.plusSeconds(30)));
            assertThat(harness.alertIds(CUMULATIVE, customer)).hasSize(1);
        }
    }

    @Test
    void cinqOperationsEnDeuxMinutesDeclenchentUneSeuleAlerte() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var seconds : new int[] {0, 30, 60, 90, 110}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(), customer, account, "10.00", "EUR", T0, seconds));
            }
            assertThat(harness.alertIds(RAPID, customer)).hasSize(1);
            assertThat(harness.detections)
                    .allSatisfy(d -> assertThat(d.severity()).isEqualTo("MEDIUM"));
        }
    }

    @Test
    void quatreOperationsNeDeclenchentAucuneAlerte() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var seconds : new int[] {0, 30, 60, 90}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(), customer, account, "10.00", "EUR", T0, seconds));
            }
            assertThat(harness.alertIds(RAPID, customer)).isEmpty();
        }
    }

    @Test
    void cinqOperationsRepartiesSurTroisMinutesNeDeclenchentAucuneAlerte() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var seconds : new int[] {0, 45, 90, 135, 180}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(), customer, account, "10.00", "EUR", T0, seconds));
            }
            assertThat(harness.alertIds(RAPID, customer)).isEmpty();
        }
    }

    @Test
    void unCumulDeRetraitsAuDelaDe10000EurSurVingtQuatreHeuresDeclencheUneAlerte() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var hours : new int[] {0, 1, 2, 3}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(),
                                customer,
                                account,
                                "2600.00",
                                "EUR",
                                T0,
                                hours * 3600));
            }
            assertThat(harness.alertIds(CUMULATIVE, customer)).hasSize(1);
            assertThat(harness.detections)
                    .filteredOn(d -> d.ruleCode().equals(CUMULATIVE))
                    .allSatisfy(d -> assertThat(d.severity()).isEqualTo("HIGH"));
        }
    }

    @Test
    void uneSommeEgaleAuPlafondNeDeclencheRien() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var hours : new int[] {0, 1, 2, 3}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(),
                                customer,
                                account,
                                "2500.00",
                                "EUR",
                                T0,
                                hours * 3600));
            }
            assertThat(harness.alertIds(CUMULATIVE, customer)).isEmpty();
        }
    }

    @Test
    void lesOperationsHorsEurNEntrentPasDansLeCumul() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var hours : new int[] {0, 1, 2, 3}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(),
                                customer,
                                account,
                                "2600.00",
                                "USD",
                                T0,
                                hours * 3600));
            }
            assertThat(harness.alertIds(CUMULATIVE, customer)).isEmpty();
        }
    }

    @Test
    void lesDepotsNeComptentPasDansLeCumul() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var hours : new int[] {0, 1, 2, 3}) {
                harness.transactions.pipeInput(
                        deposit(UUID.randomUUID(), customer, account, "5000.00", T0, hours * 3600));
            }
            assertThat(harness.alertIds(CUMULATIVE, customer)).isEmpty();
        }
    }

    @Test
    void unRejeuDuMemeEvenementNeCompteQuUneFois() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        var replayed = UUID.randomUUID();
        var message = withdrawal(replayed, customer, account, "10.00", "EUR", T0, 90);
        try (var harness = new Harness()) {
            for (var seconds : new int[] {0, 30, 60}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(), customer, account, "10.00", "EUR", T0, seconds));
            }
            // Le même événement livré trois fois : quatre opérations distinctes, pas cinq
            harness.transactions.pipeInput(message);
            harness.transactions.pipeInput(message);
            harness.transactions.pipeInput(message);
            assertThat(harness.alertIds(RAPID, customer)).isEmpty();
        }
    }

    @Test
    void unRejeuQuiAtteintLeSeuilNeCreeQuUneSeuleAlerte() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        var fifth = withdrawal(UUID.randomUUID(), customer, account, "10.00", "EUR", T0, 110);
        try (var harness = new Harness()) {
            for (var seconds : new int[] {0, 30, 60, 90}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(), customer, account, "10.00", "EUR", T0, seconds));
            }
            harness.transactions.pipeInput(fifth);
            harness.transactions.pipeInput(fifth);
            assertThat(harness.alertIds(RAPID, customer)).hasSize(1);
        }
    }

    @Test
    void deuxClientsSontComptesSeparement() {
        var alice = UUID.randomUUID();
        var bob = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var seconds : new int[] {0, 30, 60, 90, 110}) {
                harness.transactions.pipeInput(
                        withdrawal(UUID.randomUUID(), alice, account, "10.00", "EUR", T0, seconds));
            }
            for (var seconds : new int[] {0, 30, 60, 90}) {
                harness.transactions.pipeInput(
                        withdrawal(UUID.randomUUID(), bob, account, "10.00", "EUR", T0, seconds));
            }
            assertThat(harness.alertIds(RAPID, alice)).hasSize(1);
            assertThat(harness.alertIds(RAPID, bob)).isEmpty();
        }
    }

    @Test
    void unVirementEmisCompteCommeUneOperationDuClientSource() {
        var source = UUID.randomUUID();
        var destination = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            harness.transactions.pipeInput(
                    withdrawal(UUID.randomUUID(), source, account, "10.00", "EUR", T0, 0));
            harness.transactions.pipeInput(
                    withdrawal(UUID.randomUUID(), source, account, "10.00", "EUR", T0, 30));
            harness.transfers.pipeInput(
                    transfer(UUID.randomUUID(), source, destination, "10.00", T0, 60));
            harness.transactions.pipeInput(
                    deposit(UUID.randomUUID(), source, account, "10.00", T0, 90));
            harness.transactions.pipeInput(
                    withdrawal(UUID.randomUUID(), source, account, "10.00", "EUR", T0, 110));
            assertThat(harness.alertIds(RAPID, source)).hasSize(1);
            assertThat(harness.alertIds(RAPID, destination)).isEmpty();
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
            harness.transactions.pipeInput(compensation);
            harness.transactions.pipeInput("{\"eventId\":\"pas-un-uuid\"}");
            assertThat(harness.detections).isEmpty();
        }
    }

    @Test
    void desMilliersDOperationsDonnentUneSeuleAlerteParRegleRapidement() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            assertTimeout(
                    Duration.ofSeconds(60),
                    () -> {
                        for (var index = 0; index < 20_000; index++) {
                            harness.transactions.pipeInput(
                                    withdrawal(
                                            UUID.randomUUID(),
                                            customer,
                                            account,
                                            "1.00",
                                            "EUR",
                                            T0.plusMillis(index * 5L),
                                            0));
                        }
                    });
            assertThat(harness.detections)
                    .extracting(FraudDetection::ruleCode)
                    .containsExactlyInAnyOrder(RAPID, CUMULATIVE);
        }
    }

    @Test
    void desOperationsEnDesordreSontEvalueesAvecLeursVoisines() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            // Une partition en avance de deux heures, puis le rattrapage dans le désordre
            harness.transactions.pipeInput(
                    withdrawal(UUID.randomUUID(), customer, account, "10.00", "EUR", T0, 7200));
            for (var seconds : new int[] {110, 0, 90, 30, 60}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(), customer, account, "10.00", "EUR", T0, seconds));
            }
            assertThat(harness.alertIds(RAPID, customer)).hasSize(1);
        }
    }

    @Test
    void unRetraitEnRetardCompleteUneFenetreDeCumulPosterieure() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            for (var hours : new int[] {20, 21, 1}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(),
                                customer,
                                account,
                                "4000.00",
                                "EUR",
                                T0,
                                hours * 3600));
            }
            assertThat(harness.detections)
                    .singleElement()
                    .satisfies(d -> {
                        assertThat(d.ruleCode()).isEqualTo(CUMULATIVE);
                        assertThat(d.detectedAt()).isEqualTo(T0.plusSeconds(21 * 3600));
                    });
        }
    }

    @Test
    void laPurgeOublieUnClientInactif() {
        var idle = UUID.randomUUID();
        var active = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness()) {
            harness.transactions.pipeInput(
                    withdrawal(UUID.randomUUID(), idle, account, "10.00", "EUR", T0, 0));
            harness.transactions.pipeInput(
                    withdrawal(UUID.randomUUID(), active, account, "10.00", "EUR", T0, 100_000));
            harness.driver.advanceWallClockTime(FraudRulesProcessor.PURGE_INTERVAL);

            KeyValueStore<String, String> store =
                    harness.driver.getKeyValueStore(FraudStreamsTopology.STORE);
            var keys = new ArrayList<String>();
            try (var entries = store.all()) {
                entries.forEachRemaining(entry -> keys.add(entry.key));
            }
            assertThat(keys).isNotEmpty().allMatch(key -> key.startsWith(active.toString()));
        }
    }

    @Test
    void unHistoriqueTropAncienNeMasquePasUneFraudeRecente() {
        var customer = UUID.randomUUID();
        var account = UUID.randomUUID();
        try (var harness = new Harness(Duration.ofHours(24))) {
            // Trois retraits rejoués de plus de 24 h, puis un retrait récent du même client
            for (var hours : new int[] {0, 1, 2, 20}) {
                harness.transactions.pipeInput(
                        withdrawal(
                                UUID.randomUUID(),
                                customer,
                                account,
                                "4000.00",
                                "EUR",
                                T0,
                                hours * 3600));
            }
            assertThat(harness.detections)
                    .singleElement()
                    .satisfies(d ->
                            assertThat(d.detectedAt()).isEqualTo(T0.plus(Duration.ofHours(20))));
        }
    }

    @Test
    void lesFenetresSontDecritesDansLaBonneUnite() {
        assertThat(FraudStreamsTopology.describeWindow(Duration.ofSeconds(30)))
                .isEqualTo("30 secondes");
        assertThat(FraudStreamsTopology.describeWindow(Duration.ofMinutes(90)))
                .isEqualTo("90 minutes");
        assertThat(FraudStreamsTopology.describeWindow(Duration.ofHours(24)))
                .isEqualTo("24 heures");
    }

    /** Topologie branchée sur un pilote de test : les détections sont collectées en mémoire. */
    private static final class Harness implements AutoCloseable {

        final List<FraudDetection> detections = new ArrayList<>();
        final TopologyTestDriver driver;
        final TestInputTopic<String, String> transactions;
        final TestInputTopic<String, String> transfers;

        Harness() {
            this(null);
        }

        /** {@code maxAge} non nul : le filtre d'âge, à l'heure {@code T0 + 30 h}, précède. */
        Harness(Duration maxAge) {
            Predicate<FraudDetection> sink = detections::add;
            if (maxAge != null) {
                var clock = Clock.fixed(T0.plus(Duration.ofHours(30)), ZoneOffset.UTC);
                sink =
                        new DetectionAgeFilter(
                                detections::add, maxAge, clock, new SimpleMeterRegistry());
            }
            var builder = new StreamsBuilder();
            var mapper = JsonMapper.builder().build();
            new FraudStreamsTopology(
                            PROPERTIES,
                            mapper,
                            sink,
                            true,
                            Duration.ofMinutes(10),
                            new SimpleMeterRegistry())
                    .build(builder);
            var config = new Properties();
            config.put(StreamsConfig.APPLICATION_ID_CONFIG, "analytics-fraud-streams-test");
            config.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:9092");
            driver = new TopologyTestDriver(builder.build(), config);
            transactions =
                    driver.createInputTopic(
                            FraudStreamsTopology.TOPIC_TRANSACTIONS,
                            new StringSerializer(),
                            new StringSerializer());
            transfers =
                    driver.createInputTopic(
                            FraudStreamsTopology.TOPIC_TRANSFERS,
                            new StringSerializer(),
                            new StringSerializer());
        }

        /** Identifiants d'alerte distincts détectés pour ce client et cette règle. */
        List<UUID> alertIds(String ruleCode, UUID customer) {
            return detections.stream()
                    .filter(d -> d.ruleCode().equals(ruleCode) && d.customerId().equals(customer))
                    .map(FraudDetection::computeAlertId)
                    .distinct()
                    .toList();
        }

        @Override
        public void close() {
            driver.close();
        }
    }

    private static String withdrawal(
            UUID eventId,
            UUID customer,
            UUID account,
            String amount,
            String currency,
            Instant start,
            int seconds) {
        return banking(
                eventId,
                "WithdrawalCompleted",
                customer,
                account,
                amount,
                currency,
                start.plusSeconds(seconds));
    }

    private static String withdrawalAt(
            UUID eventId,
            UUID customer,
            UUID account,
            String amount,
            String currency,
            Instant occurredAt) {
        return banking(
                eventId, "WithdrawalCompleted", customer, account, amount, currency, occurredAt);
    }

    private static String deposit(
            UUID eventId, UUID customer, UUID account, String amount, Instant start, int seconds) {
        return banking(
                eventId,
                "DepositCompleted",
                customer,
                account,
                amount,
                "EUR",
                start.plusSeconds(seconds));
    }

    private static String banking(
            UUID eventId,
            String type,
            UUID customer,
            UUID account,
            String amount,
            String currency,
            Instant occurredAt) {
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
                        account,
                        customer,
                        amount,
                        currency);
    }

    private static String transfer(
            UUID eventId,
            UUID source,
            UUID destination,
            String amount,
            Instant start,
            int seconds) {
        return """
        {"eventId":"%s","eventType":"TransferCompleted","eventVersion":1,"occurredAt":"%s",\
        "producer":"banking-service","payload":{"transferId":"%s","sourceAccountId":"%s",\
        "sourceCustomerId":"%s","destinationAccountId":"%s","destinationCustomerId":"%s",\
        "amount":"%s","currency":"EUR","performedByRole":"CLIENT"}}\
        """
                .formatted(
                        eventId,
                        start.plusSeconds(seconds),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        source,
                        UUID.randomUUID(),
                        destination,
                        amount);
    }
}
