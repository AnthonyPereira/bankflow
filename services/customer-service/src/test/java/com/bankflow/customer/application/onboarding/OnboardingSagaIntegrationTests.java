package com.bankflow.customer.application.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bankflow.customer.CustomerApiTestSupport;
import com.bankflow.customer.domain.customer.CustomerStatus;
import com.bankflow.customer.domain.onboarding.OnboardingSaga;
import com.bankflow.customer.domain.onboarding.OnboardingSagaRepository;
import com.bankflow.customer.domain.onboarding.OnboardingSagaState;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saga d'initialisation client de bout en bout (ADR-010) : commande publiée dans l'outbox, réponses
 * du Banking Service consommées, compensation et reprise des sagas sans progrès.
 */
class OnboardingSagaIntegrationTests extends CustomerApiTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private OnboardingSagaRepository sagaRepository;
    @Autowired private OnboardingSagaService sagaService;
    @Autowired private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;

    /** Le contexte (et la base) sont partagés entre les classes : on repart d'un état connu. */
    @BeforeEach
    void clearSagas() {
        jdbcTemplate.update("DELETE FROM onboarding_sagas");
    }

    @Test
    void laCreationDuneFicheClientDemarreLaSagaEtPublieOpenWelcomeAccount() throws Exception {
        var userId = UUID.randomUUID();
        registrationService.registerUser(UUID.randomUUID(), userId, generateUniqueEmail(), false);
        var customer = customerRepository.findByUserId(userId).orElseThrow();

        awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);
        var commands =
                awaitEvents(
                        OnboardingCommands.COMMANDS_TOPIC,
                        customer.getId().toString(),
                        "OpenWelcomeAccount",
                        1);
        var payload = commands.get(0).get("payload");
        assertThat(payload.get("sagaId").asString()).isNotBlank();
        assertThat(payload.get("customerId").asString()).isEqualTo(customer.getId().toString());
    }

    @Test
    void unClientDeDemonstrationOuUneFicheExistanteNeDemarrePasDeSaga() {
        registrationService.registerUser(
                UUID.randomUUID(), UUID.randomUUID(), generateUniqueEmail(), true);
        assertThat(sagaRepository.findAll()).isEmpty();

        var userId = UUID.randomUUID();
        registrationService.registerUser(UUID.randomUUID(), userId, generateUniqueEmail(), false);
        var customer = customerRepository.findByUserId(userId).orElseThrow();
        registrationService.registerUser(
                UUID.randomUUID(), userId, "autre@" + UUID.randomUUID() + ".test", false);
        assertThat(sagaRepository.findAll()).hasSize(1);
        assertThat(customerRepository.findByUserId(userId).orElseThrow().getId())
                .isEqualTo(customer.getId());
    }

    @Test
    void leParcoursNominalPasseParBonusRequestedPuisCompleted() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);

        sendReply("WelcomeAccountOpened", saga, null, null);
        awaitSaga(customer.getId(), OnboardingSagaState.BONUS_REQUESTED);
        awaitEvents(
                OnboardingCommands.COMMANDS_TOPIC,
                customer.getId().toString(),
                "GrantWelcomeBonus",
                1);

        sendReply("WelcomeBonusGranted", saga, null, null);
        awaitSaga(customer.getId(), OnboardingSagaState.COMPLETED);
        collectEventsDuring(
                OnboardingCommands.FAILURES_TOPIC,
                customer.getId().toString(),
                "OnboardingFailed",
                Duration.ofSeconds(3));
    }

    @Test
    void unEchecCompensePuisSuspendLaFicheEtNotifieAuth() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);

        sendReply("WelcomeStepFailed", saga, null, "compte refusé");
        awaitSaga(customer.getId(), OnboardingSagaState.COMPENSATING);
        awaitEvents(
                OnboardingCommands.COMMANDS_TOPIC, customer.getId().toString(), "CancelWelcome", 1);

        sendReply("WelcomeCancelled", saga, null, null);
        awaitSaga(customer.getId(), OnboardingSagaState.COMPENSATED);
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline
                && customerRepository.findById(customer.getId()).orElseThrow().getStatus()
                        != CustomerStatus.SUSPENDED) {
            Thread.sleep(100);
        }
        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getStatus())
                .isEqualTo(CustomerStatus.SUSPENDED);
        awaitEvents(
                OnboardingCommands.FAILURES_TOPIC,
                customer.getId().toString(),
                "OnboardingFailed",
                1);
        awaitEvents("bank.customers", customer.getId().toString(), "CustomerUpdated", 1);
    }

    @Test
    void uneReponseWelcomeSkippedAchèveLaSagaSansCompensationNiSuspension() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);

        sendReply("WelcomeSkipped", saga, null, "Client suspendu");

        awaitSaga(customer.getId(), OnboardingSagaState.COMPLETED);
        // Le client reste actif, aucune compensation ni notification d'échec
        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getStatus())
                .isEqualTo(CustomerStatus.ACTIVE);
        Thread.sleep(2000);
        assertThat(countOutbox("CancelWelcome", customer.getId().toString())).isZero();
        assertThat(countOutbox("OnboardingFailed", customer.getId().toString())).isZero();
    }

    @Test
    void uneReponseWelcomeSkippedAussiDepuisBonusRequested() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);
        sendReply("WelcomeAccountOpened", saga, "compte-1", null);
        awaitSaga(customer.getId(), OnboardingSagaState.BONUS_REQUESTED);

        sendReply("WelcomeSkipped", saga, null, "Compte clôturé");

        awaitSaga(customer.getId(), OnboardingSagaState.COMPLETED);
        assertThat(countOutbox("CancelWelcome", customer.getId().toString())).isZero();
    }

    @Test
    void uneReponseWelcomeSkippedEstIgnoreeHorsDesEtatsEligibles() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);
        sendReply("WelcomeStepFailed", saga, null, "compte refusé");
        awaitSaga(customer.getId(), OnboardingSagaState.COMPENSATING);

        sendReply("WelcomeSkipped", saga, null, "Client suspendu");

        Thread.sleep(2000);
        assertThat(sagaRepository.findById(saga.getId()).orElseThrow().getState())
                .isEqualTo(OnboardingSagaState.COMPENSATING);
    }

    @Test
    void lesReponsesDupliqueesNeFontProgresserLaSagaQuUneFois() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);

        sendReply("WelcomeAccountOpened", saga, "compte-1", null);
        sendReply("WelcomeAccountOpened", saga, "compte-1", null);
        awaitSaga(customer.getId(), OnboardingSagaState.BONUS_REQUESTED);
        assertThat(countOutbox("GrantWelcomeBonus", customer.getId().toString())).isEqualTo(1);

        sendReply("WelcomeBonusGranted", saga, "compte-1", null);
        sendReply("WelcomeBonusGranted", saga, "compte-1", null);
        awaitSaga(customer.getId(), OnboardingSagaState.COMPLETED);
        assertThat(countOutbox("GrantWelcomeBonus", customer.getId().toString())).isEqualTo(1);
    }

    @Test
    void lesReponsesDuneAutreSagaSontIgnorees() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);

        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("eventId", UUID.randomUUID());
        envelope.put("eventType", "WelcomeAccountOpened");
        envelope.put("eventVersion", 1);
        envelope.put("occurredAt", Instant.now());
        envelope.put("producer", "banking-service");
        envelope.put(
                "payload",
                Map.of(
                        "sagaId", UUID.randomUUID(),
                        "customerId", customer.getId()));
        kafkaTemplate
                .send(
                        "bank.onboarding-replies",
                        customer.getId().toString(),
                        JSON.writeValueAsString(envelope))
                .get();

        Thread.sleep(2000);
        assertThat(sagaRepository.findById(saga.getId()).orElseThrow().getState())
                .isEqualTo(OnboardingSagaState.ACCOUNT_REQUESTED);
        assertThat(countOutbox("GrantWelcomeBonus", customer.getId().toString())).isZero();
    }

    @Test
    void uneSagaSansProgresEstRepublieeIndefinimentSansCompensation() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);

        for (var attempt = 1; attempt <= 7; attempt++) {
            ageSaga(saga, Duration.ofMinutes(10));
            sagaService.recoverStalledSagas();
            var current = sagaRepository.findById(saga.getId()).orElseThrow();
            assertThat(current.getState()).isEqualTo(OnboardingSagaState.ACCOUNT_REQUESTED);
            assertThat(current.getAttempts()).isEqualTo(attempt);
            awaitEvents(
                    OnboardingCommands.COMMANDS_TOPIC,
                    customer.getId().toString(),
                    "OpenWelcomeAccount",
                    attempt + 1);
        }
        // Aucune compensation : un délai dépassé n'est pas un refus
        assertThat(countOutbox("CancelWelcome", customer.getId().toString())).isZero();
    }

    @Test
    void uneInstancePerimeeEstRefuseeParLeVerrouOptimiste() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);
        var stale = sagaRepository.findById(saga.getId()).orElseThrow();

        // Une autre exécution fait progresser la saga pendant ce temps
        var fresh = sagaRepository.findById(saga.getId()).orElseThrow();
        fresh.transitionTo(OnboardingSagaState.BONUS_REQUESTED, Instant.now());
        sagaRepository.saveAndFlush(fresh);

        stale.transitionTo(OnboardingSagaState.COMPLETED, Instant.now());
        assertThatThrownBy(() -> sagaRepository.saveAndFlush(stale))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void unRefusDAnnulationPasseLaSagaEnRevueManuelleSansSuspendreLeClient() throws Exception {
        var customer = createCustomer(generateUniqueEmail(), false);
        var saga = awaitSaga(customer.getId(), OnboardingSagaState.ACCOUNT_REQUESTED);

        sendReply("WelcomeStepFailed", saga, null, "compte refusé");
        awaitSaga(customer.getId(), OnboardingSagaState.COMPENSATING);

        sendReply("WelcomeCancellationRefused", saga, null, "Le solde du compte a changé");
        awaitSaga(customer.getId(), OnboardingSagaState.MANUAL_REVIEW);
        // Le client n'est pas suspendu et aucun échec n'est notifié à l'Auth Service
        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getStatus())
                .isEqualTo(CustomerStatus.ACTIVE);
        Thread.sleep(2000);
        assertThat(countOutbox("OnboardingFailed", customer.getId().toString())).isZero();
    }

    private OnboardingSaga awaitSaga(UUID customerId, OnboardingSagaState expected)
            throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var saga = sagaRepository.findByCustomerId(customerId);
            if (saga.isPresent() && saga.get().getState() == expected) {
                return saga.get();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Saga du client " + customerId + " jamais en état " + expected);
    }

    private void sendReply(String eventType, OnboardingSaga saga, String accountId, String reason)
            throws Exception {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("sagaId", saga.getId().toString());
        payload.put("customerId", saga.getCustomerId().toString());
        payload.put("accountId", accountId);
        payload.put("reason", reason);
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("eventId", UUID.randomUUID());
        envelope.put("eventType", eventType);
        envelope.put("eventVersion", 1);
        envelope.put("occurredAt", Instant.now());
        envelope.put("producer", "banking-service");
        envelope.put("payload", payload);
        kafkaTemplate
                .send(
                        "bank.onboarding-replies",
                        saga.getCustomerId().toString(),
                        JSON.writeValueAsString(envelope))
                .get();
    }

    /** Vieillit la saga pour qu'elle soit reprise par la tâche planifiée. */
    private void ageSaga(OnboardingSaga saga, Duration age) {
        jdbcTemplate.update(
                "UPDATE onboarding_sagas SET updated_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(age)),
                saga.getId());
    }

    private int countOutbox(String eventType, String messageKey) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = ? AND message_key = ?",
                Integer.class,
                eventType,
                messageKey);
    }
}
