package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.account.Account;
import com.bankflow.banking.domain.account.AccountNumberGenerator;
import com.bankflow.banking.domain.account.AccountRepository;
import com.bankflow.banking.domain.customer.CustomerStatus;
import com.bankflow.banking.domain.money.Currency;
import com.bankflow.banking.domain.money.Money;
import com.bankflow.banking.domain.transaction.Actor;
import com.bankflow.banking.domain.transaction.PerformedByRole;
import com.bankflow.banking.domain.transfer.Transfer;
import com.bankflow.banking.domain.transfer.TransferRepository;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Consommation des décisions de revue (ADR-008, section 2.2 étape 5) : exécution ou refus du
 * virement, idempotence, première décision gagnante, contrôles au moment d'exécuter.
 */
class TransferDecisionIntegrationTests extends BankingApiTestSupport {

    private static final String TOPIC = "bank.transfer-decisions";
    private static final Instant NOW = Instant.parse("2026-12-17T09:00:00Z");

    @Autowired private KafkaTemplate<String, String> kafka;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AccountRepository accounts;
    @Autowired private TransferRepository transfers;

    private final AccountNumberGenerator ibans = new AccountNumberGenerator(new SecureRandom());

    private record Setup(
            UUID sourceCustomerId,
            UUID sourceId,
            UUID destinationCustomerId,
            UUID destinationId,
            UUID transferId,
            String userToken,
            String destinationToken) {}

    /** Compte source crédité de 10 000 avec une réservation du montant donné, et le virement. */
    private Setup pendingTransfer(String amount, boolean destinationDemo) {
        var sourceUserId = UUID.randomUUID();
        var destinationUserId = UUID.randomUUID();
        var sourceCustomerId =
                createCustomerRef(sourceUserId, CustomerStatus.ACTIVE).getCustomerId();
        var destinationCustomerId =
                createCustomerRef(destinationUserId, CustomerStatus.ACTIVE, destinationDemo)
                        .getCustomerId();
        var source = accounts.saveAndFlush(openAccount(sourceCustomerId));
        var destination = accounts.saveAndFlush(openAccount(destinationCustomerId));
        var reloaded = accounts.findById(source.getId()).orElseThrow();
        reloaded.credit(new Money(new BigDecimal("10000.00"), Currency.EUR));
        reloaded.hold(new Money(new BigDecimal(amount), Currency.EUR));
        accounts.saveAndFlush(reloaded);
        var transfer =
                transfers.saveAndFlush(
                        Transfer.createPendingReview(
                                source.getId(),
                                destination.getId(),
                                new Money(new BigDecimal(amount), Currency.EUR),
                                "Virement en revue",
                                sourceCustomerId,
                                new Actor(sourceUserId, PerformedByRole.CLIENT, false),
                                NOW));
        return new Setup(
                sourceCustomerId,
                source.getId(),
                destinationCustomerId,
                destination.getId(),
                transfer.getId(),
                createToken(sourceUserId, CLIENT),
                createToken(destinationUserId, CLIENT));
    }

    private Account openAccount(UUID customerId) {
        return Account.open(customerId, ibans.generateIban(), Currency.EUR, "Compte test", NOW);
    }

    private void decide(Setup setup, String decision, String reason) throws Exception {
        decide(setup, UUID.randomUUID(), decision, reason);
    }

    private void decide(Setup setup, UUID eventId, String decision, String reason)
            throws Exception {
        var reasonJson = reason == null ? "null" : "\"" + reason + "\"";
        kafka.send(
                        TOPIC,
                        setup.transferId().toString(),
                        """
                        {"eventId":"%s","eventType":"TransferReviewDecided","eventVersion":1,\
                        "occurredAt":"%s","producer":"analytics-fraud-service",\
                        "payload":{"transferId":"%s","decision":"%s","reason":%s}}\
                        """
                                .formatted(eventId, NOW, setup.transferId(), decision, reasonJson))
                .get();
    }

    private String statusOf(UUID transferId) {
        return jdbc.queryForObject(
                "SELECT status FROM transfers WHERE id = ?::uuid",
                String.class,
                transferId.toString());
    }

    private BigDecimal balanceOf(String accountId) {
        return jdbc.queryForObject(
                "SELECT balance FROM accounts WHERE id = ?::uuid", BigDecimal.class, accountId);
    }

    private BigDecimal heldOf(String accountId) {
        return jdbc.queryForObject(
                "SELECT held_amount FROM accounts WHERE id = ?::uuid", BigDecimal.class, accountId);
    }

    private long countLegs(UUID transferId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM transactions WHERE transfer_id = ?::uuid",
                Long.class,
                transferId.toString());
    }

    /** Somme signée des écritures d'un compte (crédits moins débits). */
    private BigDecimal legDelta(String accountId) {
        return jdbc.queryForObject(
                "SELECT COALESCE(SUM(CASE direction WHEN 'CREDIT' THEN amount ELSE -amount END),"
                        + " 0) FROM ledger_entries WHERE account_id = ?::uuid",
                BigDecimal.class,
                accountId);
    }

    private List<Map<String, Object>> outboxOf(UUID transferId) {
        return jdbc.queryForList(
                "SELECT event_type, topic, payload::text AS payload FROM outbox_events"
                        + " WHERE aggregate_id = ?::uuid ORDER BY created_at",
                transferId.toString());
    }

    private void awaitTransferState(UUID transferId, Supplier<String> expectedState)
            throws InterruptedException {
        awaitTrue(() -> expectedState.get().equals(statusOf(transferId)));
    }

    @Test
    void uneApprobationExecuteLeVirementEquilibreLeLedgerEtLeveLaReservation() throws Exception {
        var setup = pendingTransfer("6000.00", false);

        decide(setup, "APPROVED", null);

        awaitTransferState(setup.transferId(), () -> "COMPLETED");
        assertThat(balanceOf(setup.sourceId().toString())).isEqualByComparingTo("4000.00");
        assertThat(balanceOf(setup.destinationId().toString())).isEqualByComparingTo("6000.00");
        assertThat(heldOf(setup.sourceId().toString())).isEqualByComparingTo("0");
        assertThat(countLegs(setup.transferId())).isEqualTo(2);
        // Le solde initial a été posé sans écriture : le ledger équilibre le déplacement du
        // virement (débit source, crédit destination) et la caisse reste équilibrée
        assertThat(legDelta(setup.sourceId().toString())).isEqualByComparingTo("-6000.00");
        assertThat(legDelta(setup.destinationId().toString())).isEqualByComparingTo("6000.00");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COALESCE(SUM(CASE direction WHEN 'CREDIT' THEN amount"
                                        + " ELSE -amount END), 0) FROM ledger_entries",
                                BigDecimal.class))
                .isEqualByComparingTo("0");
        var outbox = outboxOf(setup.transferId());
        assertThat(outbox)
                .extracting(row -> row.get("event_type"))
                .containsExactly("TransferCompleted");
        assertThat(outbox.get(0).get("topic")).isEqualTo("bank.transfers");
    }

    @Test
    void unRefusLaisseLesSoldesInchangesEtPublieTransferRejected() throws Exception {
        var setup = pendingTransfer("6000.00", false);

        decide(setup, "REJECTED", "Virement non justifié");

        awaitTransferState(setup.transferId(), () -> "REJECTED");
        assertThat(balanceOf(setup.sourceId().toString())).isEqualByComparingTo("10000.00");
        assertThat(balanceOf(setup.destinationId().toString())).isEqualByComparingTo("0");
        assertThat(heldOf(setup.sourceId().toString())).isEqualByComparingTo("0");
        assertThat(countLegs(setup.transferId())).isZero();
        var row =
                jdbc.queryForMap(
                        "SELECT rejection_code, rejection_reason FROM transfers"
                                + " WHERE id = ?::uuid",
                        setup.transferId().toString());
        assertThat(row.get("rejection_code")).isEqualTo("REVIEW_REJECTED");
        assertThat(row.get("rejection_reason")).isEqualTo("Virement non justifié");
        var outbox = outboxOf(setup.transferId());
        assertThat(outbox)
                .extracting(row2 -> row2.get("event_type") + ":" + row2.get("topic"))
                .containsExactly("TransferRejected:bank.transfer-outcomes");
        assertThat(outbox.get(0).get("payload"))
                .asString()
                .contains("REVIEW_REJECTED", "Virement non justifié");
    }

    @Test
    void uneDoubleLivraisonNExecuteLeVirementQuUneFois() throws Exception {
        var setup = pendingTransfer("6000.00", false);
        var eventId = UUID.randomUUID();

        decide(setup, eventId, "APPROVED", null);
        decide(setup, eventId, "APPROVED", null);
        awaitTransferState(setup.transferId(), () -> "COMPLETED");
        awaitOutboxEvent(setup.transferId(), "TransferCompleted", 1);

        assertThat(countLegs(setup.transferId())).isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM processed_events WHERE event_id = ?::uuid",
                                Integer.class,
                                eventId.toString()))
                .isEqualTo(1);
        assertThat(balanceOf(setup.sourceId().toString())).isEqualByComparingTo("4000.00");
        assertThat(balanceOf(setup.destinationId().toString())).isEqualByComparingTo("6000.00");
    }

    @Test
    void laPremiereDeDeuxDecisionsContradictoiresGagne() throws Exception {
        var setup = pendingTransfer("6000.00", false);

        decide(setup, "APPROVED", null);
        awaitTransferState(setup.transferId(), () -> "COMPLETED");
        decide(setup, "REJECTED", "Décision tardive");
        awaitOutboxEvent(setup.transferId(), "TransferCompleted", 1);

        assertThat(statusOf(setup.transferId())).isEqualTo("COMPLETED");
        assertThat(
                        jdbc.queryForList(
                                "SELECT event_type FROM outbox_events WHERE aggregate_id ="
                                        + " ?::uuid AND event_type = 'TransferRejected'",
                                setup.transferId().toString()))
                .isEmpty();
        assertThat(countLegs(setup.transferId())).isEqualTo(2);
    }

    @Test
    void uneDestinationClotureeRefuseLeVirementSansToucherAuxSoldes() throws Exception {
        var setup = pendingTransfer("6000.00", false);
        var destination = accounts.findById(setup.destinationId()).orElseThrow();
        destination.close(NOW);
        accounts.saveAndFlush(destination);

        decide(setup, "APPROVED", null);

        awaitTransferState(setup.transferId(), () -> "REJECTED");
        assertThat(heldOf(setup.sourceId().toString())).isEqualByComparingTo("0");
        assertThat(balanceOf(setup.sourceId().toString())).isEqualByComparingTo("10000.00");
        assertThat(balanceOf(setup.destinationId().toString())).isEqualByComparingTo("0");
        var row =
                jdbc.queryForMap(
                        "SELECT rejection_code, rejection_reason FROM transfers WHERE id = ?::uuid",
                        setup.transferId().toString());
        assertThat(row.get("rejection_code")).isEqualTo("DESTINATION_ACCOUNT_CLOSED");
        assertThat(row.get("rejection_reason")).isNull();
    }

    @Test
    void unClientSourceSuspenduRefuseLeVirement() throws Exception {
        var setup = pendingTransfer("6000.00", false);
        suspendCustomer(setup.sourceCustomerId());

        decide(setup, "APPROVED", null);

        awaitTransferState(setup.transferId(), () -> "REJECTED");
        assertThat(heldOf(setup.sourceId().toString())).isEqualByComparingTo("0");
        assertThat(balanceOf(setup.sourceId().toString())).isEqualByComparingTo("10000.00");
        var row =
                jdbc.queryForMap(
                        "SELECT rejection_code, rejection_reason FROM transfers WHERE id = ?::uuid",
                        setup.transferId().toString());
        assertThat(row.get("rejection_code")).isEqualTo("CUSTOMER_SUSPENDED");
    }

    @Test
    void unVirementRejeteResteInvisiblePourLeTitulaireDeLaDestination() throws Exception {
        var setup = pendingTransfer("6000.00", false);

        decide(setup, "REJECTED", "Refusé");
        awaitTransferState(setup.transferId(), () -> "REJECTED");

        var bySource = send("GET", "/transfers/" + setup.transferId(), setup.userToken(), null);
        var byDestination =
                send("GET", "/transfers/" + setup.transferId(), setup.destinationToken(), null);
        assertThat(bySource.statusCode()).isEqualTo(200);
        assertThat(parseJson(bySource).get("status").asString()).isEqualTo("REJECTED");
        assertThat(parseJson(bySource).get("rejectionReason").asString()).isEqualTo("Refusé");
        assertThat(byDestination.statusCode()).isEqualTo(404);
    }

    @Test
    void deuxReservationsSurLeMemeCompteNeSontLeveesQuePourLeVirementDecide() throws Exception {
        var setup = pendingTransfer("6000.00", false);
        var other =
                transfers.saveAndFlush(
                        Transfer.createPendingReview(
                                setup.sourceId(),
                                setup.destinationId(),
                                new Money(new BigDecimal("2000.00"), Currency.EUR),
                                "Second virement",
                                setup.sourceCustomerId(),
                                new Actor(UUID.randomUUID(), PerformedByRole.CLIENT, false),
                                NOW));
        // La seconde réservation réduit le disponible restant : le solde couvre 10 000, la
        // première en retient 6 000, la seconde 2 000
        var source = accounts.findById(setup.sourceId()).orElseThrow();
        source.hold(new Money(new BigDecimal("2000.00"), Currency.EUR));
        accounts.saveAndFlush(source);
        assertThat(heldOf(setup.sourceId().toString())).isEqualByComparingTo("8000.00");

        decide(setup, "APPROVED", null);

        awaitTransferState(setup.transferId(), () -> "COMPLETED");
        assertThat(heldOf(setup.sourceId().toString())).isEqualByComparingTo("2000.00");
        assertThat(balanceOf(setup.sourceId().toString())).isEqualByComparingTo("4000.00");
        assertThat(statusOf(other.getId())).isEqualTo("PENDING_REVIEW");
    }

    @Test
    void unVirementInconnuArriveEnDlt() throws Exception {
        var unknown = UUID.randomUUID();
        var message =
                """
                {"eventId":"%s","eventType":"TransferReviewDecided","eventVersion":1,\
                "occurredAt":"%s","producer":"analytics-fraud-service",\
                "payload":{"transferId":"%s","decision":"APPROVED"}}\
                """
                        .formatted(UUID.randomUUID(), NOW, unknown);
        kafka.send(TOPIC, unknown.toString(), message).get();

        var inDlt = new java.util.concurrent.atomic.AtomicBoolean(false);
        var props =
                Map.<String, Object>of(
                        org.apache.kafka.clients.consumer.ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafka.getProducerFactory()
                                .getConfigurationProperties()
                                .get("bootstrap.servers"),
                        org.apache.kafka.clients.consumer.ConsumerConfig.GROUP_ID_CONFIG,
                        "test-dlt-" + UUID.randomUUID(),
                        org.apache.kafka.clients.consumer.ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest");
        try (var consumer =
                new org.apache.kafka.clients.consumer.KafkaConsumer<>(
                        props,
                        new org.apache.kafka.common.serialization.StringDeserializer(),
                        new org.apache.kafka.common.serialization.StringDeserializer())) {
            consumer.subscribe(List.of(TOPIC + ".DLT"));
            var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (System.nanoTime() < deadline && !inDlt.get()) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.value() != null && record.value().contains(unknown.toString())) {
                        inDlt.set(true);
                    }
                }
            }
        }
        assertThat(inDlt.get()).isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM transfers WHERE id = ?::uuid",
                                Integer.class,
                                unknown.toString()))
                .isZero();
    }

    private void suspendCustomer(UUID customerId) {
        jdbc.update(
                "UPDATE customer_refs SET status = 'SUSPENDED' WHERE customer_id = ?::uuid",
                customerId.toString());
    }

    private void awaitOutboxEvent(UUID transferId, String eventType, int expectedCount)
            throws InterruptedException {
        awaitTrue(() ->
                jdbc.queryForObject(
                                "SELECT count(*) FROM outbox_events WHERE aggregate_id ="
                                        + " ?::uuid AND event_type = ?",
                                Integer.class,
                                transferId.toString(),
                                eventType)
                        == expectedCount);
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Condition non remplie dans le délai imparti");
    }
}
