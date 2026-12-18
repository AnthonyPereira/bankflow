package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.account.AccountNumberGenerator;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Saga de bienvenue (ADR-008, section 2.6) : ouverture du compte, bonus versé une seule fois,
 * annulation, et commandes reçues après l'annulation.
 */
class WelcomeSagaIntegrationTests extends BankingApiTestSupport {

    private static final String TOPIC = "bank.onboarding-commands";
    private static final Instant NOW = Instant.parse("2026-12-17T09:00:00Z");

    @Autowired private KafkaTemplate<String, String> kafka;
    @Autowired private JdbcTemplate jdbc;

    private final AccountNumberGenerator ibans = new AccountNumberGenerator(new SecureRandom());

    private record Saga(UUID sagaId, UUID customerId, UUID userId) {}

    private Saga newSaga(boolean demo) {
        var userId = UUID.randomUUID();
        var customer = createCustomerRef(userId, CustomerStatus.ACTIVE, demo);
        return new Saga(UUID.randomUUID(), customer.getCustomerId(), userId);
    }

    private void send(String eventType, Saga saga) throws Exception {
        send(eventType, saga, UUID.randomUUID());
    }

    private void send(String eventType, Saga saga, UUID eventId) throws Exception {
        kafka.send(
                        TOPIC,
                        saga.customerId().toString(),
                        """
                        {"eventId":"%s","eventType":"%s","eventVersion":1,\
                        "occurredAt":"%s","producer":"customer-service",\
                        "payload":{"sagaId":"%s","customerId":"%s"}}\
                        """
                                .formatted(
                                        eventId, eventType, NOW, saga.sagaId(), saga.customerId()))
                .get();
    }

    /** Attend la ligne welcome_accounts de la saga et renvoie l'identifiant du compte ouvert. */
    private UUID awaitOpenedAccount(Saga saga) throws InterruptedException {
        awaitTrue(() -> countWelcomeRows(saga) == 1);
        return UUID.fromString(
                jdbc.queryForObject(
                        "SELECT account_id FROM welcome_accounts WHERE saga_id = ?::uuid",
                        String.class,
                        saga.sagaId().toString()));
    }

    private int countWelcomeRows(Saga saga) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM welcome_accounts WHERE saga_id = ?::uuid",
                Integer.class,
                saga.sagaId().toString());
    }

    private BigDecimal balanceOf(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT balance FROM accounts WHERE id = ?::uuid",
                BigDecimal.class,
                accountId.toString());
    }

    private String accountStatus(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT status FROM accounts WHERE id = ?::uuid",
                String.class,
                accountId.toString());
    }

    private boolean isCancelled(Saga saga) {
        return jdbc.queryForObject(
                "SELECT cancelled FROM welcome_accounts WHERE saga_id = ?::uuid",
                Boolean.class,
                saga.sagaId().toString());
    }

    private List<Map<String, Object>> replies(Saga saga) {
        return jdbc.queryForList(
                "SELECT event_type, payload::text AS payload FROM outbox_events"
                        + " WHERE aggregate_id = ?::uuid AND topic = 'bank.onboarding-replies'"
                        + " ORDER BY created_at",
                saga.sagaId().toString());
    }

    private void awaitReply(Saga saga, String eventType, int expectedCount)
            throws InterruptedException {
        awaitTrue(() ->
                replies(saga).stream()
                                .filter(row -> eventType.equals(row.get("event_type")))
                                .count()
                        == expectedCount);
    }

    @Test
    void louvertureCreeLeCompteEtRepondWelcomeAccountOpened() throws Exception {
        var saga = newSaga(false);

        send("OpenWelcomeAccount", saga);

        var accountId = awaitOpenedAccount(saga);
        assertThat(accountStatus(accountId)).isEqualTo("ACTIVE");
        assertThat(balanceOf(accountId)).isEqualByComparingTo("0");
        assertThat(accountCurrency(accountId)).isEqualTo("EUR");
        awaitReply(saga, "WelcomeAccountOpened", 1);
        assertThat(replies(saga).get(0).get("payload"))
                .asString()
                .contains(saga.sagaId().toString(), saga.customerId().toString());
        // Le compte ouvert publie aussi AccountCreated sur bank.accounts
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outbox_events WHERE event_type ="
                                        + " 'AccountCreated' AND aggregate_id = ?::uuid",
                                Integer.class,
                                accountId.toString()))
                .isEqualTo(1);
    }

    private String accountCurrency(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT currency FROM accounts WHERE id = ?::uuid",
                String.class,
                accountId.toString());
    }

    @Test
    void leBonusEstVerseUneSeuleFoisEtRepondWelcomeBonusGranted() throws Exception {
        var saga = newSaga(false);
        send("OpenWelcomeAccount", saga);
        var accountId = awaitOpenedAccount(saga);

        send("GrantWelcomeBonus", saga);
        send("GrantWelcomeBonus", saga, UUID.randomUUID());
        awaitReply(saga, "WelcomeBonusGranted", 2);

        awaitTrue(() ->
                jdbc.queryForObject(
                                "SELECT count(*) FROM transactions WHERE account_id ="
                                        + " ?::uuid AND description = 'Bonus de bienvenue'",
                                Integer.class,
                                accountId.toString())
                        == 1);
        assertThat(balanceOf(accountId)).isEqualByComparingTo("50.00");
        // Le dépôt du bonus publie DepositCompleted
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outbox_events WHERE event_type ="
                                        + " 'DepositCompleted' AND payload::text LIKE ?",
                                Integer.class,
                                "%" + accountId + "%"))
                .isEqualTo(1);
        // L'invariant du ledger est préservé
        assertLedgerInvariants(jdbc, accountId.toString());
    }

    @Test
    void lannulationApresLeBonusReprendLeBonusClotureLeCompteEtRepond() throws Exception {
        var saga = newSaga(false);
        send("OpenWelcomeAccount", saga);
        var accountId = awaitOpenedAccount(saga);
        send("GrantWelcomeBonus", saga);
        awaitReply(saga, "WelcomeBonusGranted", 1);

        send("CancelWelcome", saga);

        awaitReply(saga, "WelcomeCancelled", 1);
        awaitTrue(() -> isCancelled(saga));
        // Le bonus est repris par une écriture inverse : le solde revient à zéro
        assertThat(balanceOf(accountId)).isEqualByComparingTo("0");
        assertThat(accountStatus(accountId)).isEqualTo("CLOSED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outbox_events WHERE event_type ="
                                        + " 'AccountClosed' AND aggregate_id = ?::uuid",
                                Integer.class,
                                accountId.toString()))
                .isEqualTo(1);
        assertLedgerInvariants(jdbc, accountId.toString());
        var payloads = replies(saga).stream().map(row -> row.get("payload")).toList();
        assertThat(payloads.get(payloads.size() - 1))
                .asString()
                .contains(saga.sagaId().toString(), accountId.toString());
    }

    @Test
    void uneCommandeRecueApresLannulationNeFaitRien() throws Exception {
        var saga = newSaga(false);
        send("OpenWelcomeAccount", saga);
        var accountId = awaitOpenedAccount(saga);
        send("CancelWelcome", saga);
        awaitReply(saga, "WelcomeCancelled", 1);

        send("OpenWelcomeAccount", saga, UUID.randomUUID());
        send("GrantWelcomeBonus", saga, UUID.randomUUID());

        // Les commandes tardives sont acquittées sans effet : on laisse le temps aux consumers.
        Thread.sleep(1000);
        assertThat(balanceOf(accountId)).isEqualByComparingTo("0");
        assertThat(accountStatus(accountId)).isEqualTo("CLOSED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM transactions WHERE account_id = ?::uuid",
                                Integer.class,
                                accountId.toString()))
                .isZero();
        // Aucune réponse d'ouverture ou de bonus après l'annulation
        assertThat(replies(saga))
                .extracting(row -> row.get("event_type"))
                .containsExactlyInAnyOrder("WelcomeAccountOpened", "WelcomeCancelled");
    }

    @Test
    void unClientDeDemonstrationRepondWelcomeStepFailed() throws Exception {
        var saga = newSaga(true);

        send("OpenWelcomeAccount", saga);

        awaitReply(saga, "WelcomeStepFailed", 1);
        assertThat(countWelcomeRows(saga)).isZero();
        assertThat(replies(saga).get(0).get("payload")).asString().contains("démonstration");
    }

    @Test
    void unClientSuspenduRepondWelcomeSkippedEtLaisseUneTraceAnnulee() throws Exception {
        var userId = UUID.randomUUID();
        var customer = createCustomerRef(userId, CustomerStatus.SUSPENDED, false);
        var saga = new Saga(UUID.randomUUID(), customer.getCustomerId(), userId);

        send("OpenWelcomeAccount", saga);

        awaitReply(saga, "WelcomeSkipped", 1);
        awaitTrue(() -> countWelcomeRows(saga) == 1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT account_id FROM welcome_accounts WHERE saga_id = ?::uuid",
                                Object.class,
                                saga.sagaId().toString()))
                .isNull();
        assertThat(isCancelled(saga)).isTrue();
    }

    @Test
    void uneOuvertureRepublieeApresReactivationDuClientNeRouvreRien() throws Exception {
        var userId = UUID.randomUUID();
        var customer = createCustomerRef(userId, CustomerStatus.SUSPENDED, false);
        var saga = new Saga(UUID.randomUUID(), customer.getCustomerId(), userId);
        send("OpenWelcomeAccount", saga);
        awaitReply(saga, "WelcomeSkipped", 1);

        // Le client est réactivé, puis une commande republiée arrive
        jdbc.update(
                "UPDATE customer_refs SET status = 'ACTIVE' WHERE customer_id = ?::uuid",
                customer.getCustomerId().toString());
        send("OpenWelcomeAccount", saga, UUID.randomUUID());
        send("GrantWelcomeBonus", saga, UUID.randomUUID());

        // La saga est déjà annulée : aucune ouverture, aucun bonus, aucune nouvelle réponse
        Thread.sleep(1000);
        assertThat(countWelcomeRows(saga)).isEqualTo(1);
        assertThat(isCancelled(saga)).isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM accounts WHERE customer_id = ?::uuid",
                                Integer.class,
                                saga.customerId().toString()))
                .isZero();
        assertThat(replies(saga))
                .extracting(row -> row.get("event_type"))
                .containsExactly("WelcomeSkipped");
    }

    @Test
    void unBonusRepublieApresUnSkipSurCompteClotureNEstPasVerse() throws Exception {
        var saga = newSaga(false);
        send("OpenWelcomeAccount", saga);
        var accountId = awaitOpenedAccount(saga);
        jdbc.update(
                "UPDATE accounts SET status = 'CLOSED', closed_at = now() WHERE id = ?::uuid",
                accountId.toString());
        send("GrantWelcomeBonus", saga);
        awaitReply(saga, "WelcomeSkipped", 1);

        // Une commande republiée arrive après la clôture
        send("GrantWelcomeBonus", saga, UUID.randomUUID());

        // La saga est annulée : ni bonus ni nouvelle réponse
        Thread.sleep(1000);
        assertThat(balanceOf(accountId)).isEqualByComparingTo("0");
        assertThat(isCancelled(saga)).isTrue();
        assertThat(replies(saga))
                .extracting(row -> row.get("event_type"))
                .containsExactly("WelcomeAccountOpened", "WelcomeSkipped");
    }

    @Test
    void uneAnnulationSansOuvertureTraceUneLigneAnnuleeSansCompte() throws Exception {
        var saga = newSaga(false);

        send("CancelWelcome", saga);

        awaitReply(saga, "WelcomeCancelled", 1);
        awaitTrue(() -> countWelcomeRows(saga) == 1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT account_id FROM welcome_accounts WHERE saga_id = ?::uuid",
                                Object.class,
                                saga.sagaId().toString()))
                .isNull();
        assertThat(isCancelled(saga)).isTrue();
    }

    @Test
    void uneCommandeTardiveApresUneAnnulationSansOuvertureNeFaitRien() throws Exception {
        var saga = newSaga(false);
        send("CancelWelcome", saga);
        awaitReply(saga, "WelcomeCancelled", 1);

        send("OpenWelcomeAccount", saga, UUID.randomUUID());
        send("GrantWelcomeBonus", saga, UUID.randomUUID());

        // La ligne annulée sans compte empêche tout compte orphelin tardif.
        Thread.sleep(1000);
        assertThat(countWelcomeRows(saga)).isEqualTo(1);
        assertThat(isCancelled(saga)).isTrue();
        assertThat(replies(saga))
                .extracting(row -> row.get("event_type"))
                .containsExactly("WelcomeCancelled");
    }

    @Test
    void leBonusNEstPasVerseSurUnCompteCloture() throws Exception {
        var saga = newSaga(false);
        send("OpenWelcomeAccount", saga);
        var accountId = awaitOpenedAccount(saga);
        jdbc.update(
                "UPDATE accounts SET status = 'CLOSED', closed_at = now() WHERE id = ?::uuid",
                accountId.toString());

        send("GrantWelcomeBonus", saga);

        awaitReply(saga, "WelcomeSkipped", 1);
        assertThat(balanceOf(accountId)).isEqualByComparingTo("0");
    }

    @Test
    void unBonusDejaDepenseRefuseLAnnulation() throws Exception {
        var saga = newSaga(false);
        send("OpenWelcomeAccount", saga);
        var accountId = awaitOpenedAccount(saga);
        send("GrantWelcomeBonus", saga);
        awaitReply(saga, "WelcomeBonusGranted", 1);
        jdbc.update("UPDATE accounts SET balance = 10 WHERE id = ?::uuid", accountId.toString());

        send("CancelWelcome", saga);

        awaitReply(saga, "WelcomeCancellationRefused", 1);
        assertThat(balanceOf(accountId)).isEqualByComparingTo("10");
        assertThat(accountStatus(accountId)).isEqualTo("ACTIVE");
        assertThat(isCancelled(saga)).isFalse();
        assertThat(replies(saga).stream().map(row -> row.get("payload")).toList().getLast())
                .asString()
                .contains("Le solde du compte a changé");
    }

    @Test
    void unDepotApresLeBonusRefuseLAnnulation() throws Exception {
        var saga = newSaga(false);
        send("OpenWelcomeAccount", saga);
        var accountId = awaitOpenedAccount(saga);
        send("GrantWelcomeBonus", saga);
        awaitReply(saga, "WelcomeBonusGranted", 1);
        // Le client a déposé 1 000 € en plus du bonus
        jdbc.update(
                "UPDATE accounts SET balance = balance + 1000 WHERE id = ?::uuid",
                accountId.toString());

        send("CancelWelcome", saga);

        awaitReply(saga, "WelcomeCancellationRefused", 1);
        assertThat(balanceOf(accountId)).isEqualByComparingTo("1050.00");
        assertThat(accountStatus(accountId)).isEqualTo("ACTIVE");
        assertThat(isCancelled(saga)).isFalse();
        // Aucun compte n'est clôturé, aucune écriture inverse n'est passée
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outbox_events WHERE event_type ="
                                        + " 'AccountClosed' AND aggregate_id = ?::uuid",
                                Integer.class,
                                accountId.toString()))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outbox_events WHERE event_type ="
                                        + " 'WithdrawalCompleted' AND payload::text LIKE ?",
                                Integer.class,
                                "%" + accountId + "%"))
                .isZero();
    }

    @Test
    void desFondsRetenusRefusentLAnnulation() throws Exception {
        var saga = newSaga(false);
        send("OpenWelcomeAccount", saga);
        var accountId = awaitOpenedAccount(saga);
        jdbc.update(
                "UPDATE accounts SET held_amount = 30, balance = 30 WHERE id = ?::uuid",
                accountId.toString());

        send("CancelWelcome", saga);

        awaitReply(saga, "WelcomeCancellationRefused", 1);
        assertThat(balanceOf(accountId)).isEqualByComparingTo("30");
        assertThat(accountStatus(accountId)).isEqualTo("ACTIVE");
        assertThat(isCancelled(saga)).isFalse();
        assertThat(replies(saga).stream().map(row -> row.get("payload")).toList().getLast())
                .asString()
                .contains("Des fonds sont retenus sur le compte");
    }

    @Test
    void uneCommandeInconnueArriveEnDlt() throws Exception {
        var saga = newSaga(false);
        var eventId = UUID.randomUUID();
        kafka.send(
                        TOPIC,
                        saga.customerId().toString(),
                        """
                        {"eventId":"%s","eventType":"RestartWelcome","eventVersion":1,\
                        "occurredAt":"%s","producer":"customer-service",\
                        "payload":{"sagaId":"%s","customerId":"%s"}}\
                        """
                                .formatted(eventId, NOW, saga.sagaId(), saga.customerId()))
                .get();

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
                    if (record.value() != null && record.value().contains(eventId.toString())) {
                        inDlt.set(true);
                    }
                }
            }
        }
        assertThat(inDlt.get()).isTrue();
        assertThat(countWelcomeRows(saga)).isZero();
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
