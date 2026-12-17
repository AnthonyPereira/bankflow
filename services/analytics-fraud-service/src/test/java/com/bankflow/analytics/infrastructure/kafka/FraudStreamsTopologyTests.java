package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.application.fraud.config.FraudProperties;
import com.bankflow.analytics.application.fraud.model.FraudDetection;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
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

    /** Topologie branchée sur un pilote de test : les détections sont collectées en mémoire. */
    private static final class Harness implements AutoCloseable {

        final List<FraudDetection> detections = new ArrayList<>();
        final TopologyTestDriver driver;
        final TestInputTopic<String, String> transactions;
        final TestInputTopic<String, String> transfers;

        Harness() {
            var builder = new StreamsBuilder();
            var mapper = JsonMapper.builder().build();
            new FraudStreamsTopology(PROPERTIES, mapper, detections::add, true).build(builder);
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
                    .map(FraudDetection::alertId)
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
