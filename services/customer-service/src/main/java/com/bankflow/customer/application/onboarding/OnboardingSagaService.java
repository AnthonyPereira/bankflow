package com.bankflow.customer.application.onboarding;

import com.bankflow.customer.application.customer.CustomerAdminService;
import com.bankflow.customer.application.event.ProcessedEventRecorder;
import com.bankflow.customer.domain.customer.CustomerStatus;
import com.bankflow.customer.domain.onboarding.OnboardingSaga;
import com.bankflow.customer.domain.onboarding.OnboardingSagaRepository;
import com.bankflow.customer.domain.onboarding.OnboardingSagaState;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestre la saga d'initialisation client : compte courant puis bonus de bienvenue (ADR-008 §
 * 2.6, ADR-010). Démarrée dans la transaction qui crée la fiche client, elle avance au fil des
 * réponses du Banking Service sur {@code bank.onboarding-replies}, et se compense par {@code
 * CancelWelcome} si une étape échoue. Toutes les transitions sont idempotentes : une réponse
 * dupliquée, hors état ou d'une saga inconnue est ignorée.
 */
@Service
public class OnboardingSagaService {

    static final String CONSUMER_NAME = "customer-service-onboarding-replies";

    private static final Logger log = LoggerFactory.getLogger(OnboardingSagaService.class);

    private final OnboardingSagaRepository sagas;
    private final OnboardingCommands commands;
    private final CustomerAdminService customerAdmin;
    private final ProcessedEventRecorder processedEvents;
    private final Clock clock;
    private final int maxAttempts;
    private final Duration staleAfter;

    OnboardingSagaService(
            OnboardingSagaRepository sagas,
            OnboardingCommands commands,
            CustomerAdminService customerAdmin,
            ProcessedEventRecorder processedEvents,
            Clock clock,
            @Value("${bankflow.onboarding.max-attempts:5}") int maxAttempts,
            @Value("${bankflow.onboarding.stale-after:5m}") Duration staleAfter) {
        this.sagas = sagas;
        this.commands = commands;
        this.customerAdmin = customerAdmin;
        this.processedEvents = processedEvents;
        this.clock = clock;
        this.maxAttempts = maxAttempts;
        this.staleAfter = staleAfter;
    }

    /**
     * Démarre la saga d'une fiche client qui vient d'être créée : état {@code ACCOUNT_REQUESTED} et
     * {@code OpenWelcomeAccount} dans l'outbox, le tout dans la transaction de l'appelant.
     */
    @Transactional
    public void start(UUID customerId, UUID userId) {
        var saga = new OnboardingSaga(customerId, userId, clock.instant());
        try {
            sagas.saveAndFlush(saga);
        } catch (DataIntegrityViolationException alreadyThere) {
            // Une saga existe déjà pour ce client : ne rien republier
            log.warn("Saga d'onboarding déjà existante pour le client {}", customerId);
            return;
        }
        commands.openWelcomeAccount(saga, clock.instant());
    }

    /**
     * Applique une réponse du Banking Service. La réponse est dédupliquée sur {@code eventId} ;
     * celle d'une saga inconnue, d'une autre saga ou incohérente avec l'état courant est acquittée
     * sans effet.
     */
    @Transactional
    public void applyReply(UUID eventId, String eventType, UUID sagaId, UUID customerId) {
        if (!processedEvents.markProcessed(eventId, CONSUMER_NAME)) {
            log.info("Réponse {} {} déjà traitée", eventType, eventId);
            return;
        }
        var saga = sagas.findByCustomerId(customerId).orElse(null);
        if (saga == null) {
            log.warn("Réponse {} pour une saga inconnue (client {})", eventType, customerId);
            return;
        }
        if (!saga.getId().equals(sagaId)) {
            log.warn("Réponse {} d'une autre saga (client {}), ignorée", eventType, customerId);
            return;
        }
        var now = clock.instant();
        switch (eventType) {
            case "WelcomeAccountOpened" -> {
                if (saga.getState() != OnboardingSagaState.ACCOUNT_REQUESTED) {
                    return;
                }
                saga.transitionTo(OnboardingSagaState.BONUS_REQUESTED, now);
                commands.grantWelcomeBonus(saga, now);
            }
            case "WelcomeBonusGranted" -> {
                if (saga.getState() != OnboardingSagaState.BONUS_REQUESTED) {
                    return;
                }
                saga.transitionTo(OnboardingSagaState.COMPLETED, now);
            }
            case "WelcomeStepFailed" -> {
                if (saga.getState() != OnboardingSagaState.ACCOUNT_REQUESTED
                        && saga.getState() != OnboardingSagaState.BONUS_REQUESTED) {
                    return;
                }
                log.warn("Étape d'onboarding échouée pour le client {} : compensation", customerId);
                saga.transitionTo(OnboardingSagaState.COMPENSATING, now);
                commands.cancelWelcome(saga, now);
            }
            case "WelcomeSkipped" -> {
                // Étape sautée sans faute du service (compte clôturé ou client suspendu) : la saga
                // s'achève sans compensation, sans suspension ni notification d'échec.
                if (saga.getState() != OnboardingSagaState.ACCOUNT_REQUESTED
                        && saga.getState() != OnboardingSagaState.BONUS_REQUESTED) {
                    return;
                }
                saga.transitionTo(OnboardingSagaState.COMPLETED, now);
            }
            case "WelcomeCancelled" -> {
                if (saga.getState() != OnboardingSagaState.COMPENSATING) {
                    return;
                }
                saga.transitionTo(OnboardingSagaState.COMPENSATED, now);
                customerAdmin.changeStatus(customerId, CustomerStatus.SUSPENDED, false);
                commands.onboardingFailed(saga, now);
            }
            case "WelcomeCancellationRefused" -> {
                if (saga.getState() != OnboardingSagaState.COMPENSATING) {
                    return;
                }
                // La banque refuse d'annuler (fonds retenus ou dépensés) : décision humaine
                // nécessaire. On ne suspend pas le client et on ne notifie pas d'échec.
                log.error(
                        "Annulation du bonus refusée pour le client {} : saga en revue manuelle",
                        customerId);
                saga.transitionTo(OnboardingSagaState.MANUAL_REVIEW, now);
            }
            default -> throw new IllegalArgumentException("type de réponse inconnu : " + eventType);
        }
        log.info("Saga {} (client {}) passe en {}", sagaId, customerId, saga.getState());
    }

    /**
     * Republie la commande de l'état courant pour toute saga non terminale sans progrès depuis
     * {@code bankflow.onboarding.stale-after}, indéfiniment : un délai dépassé traduit une panne,
     * jamais un refus, et ne déclenche donc jamais de compensation. Au-delà de {@code
     * bankflow.onboarding.max-attempts} tentatives, une alerte ERROR complète la republication.
     */
    @Scheduled(fixedDelayString = "${bankflow.onboarding.poll-delay}")
    @Transactional
    public void recoverStalledSagas() {
        var now = clock.instant();
        List<OnboardingSaga> stalled = sagas.findStalled(now.minus(staleAfter));
        for (var saga : stalled) {
            saga.markRetried(now);
            if (saga.getState() != OnboardingSagaState.COMPENSATING
                    && saga.getAttempts() > maxAttempts) {
                log.error(
                        "Saga du client {} sans progrès après {} tentatives en {}",
                        saga.getCustomerId(),
                        saga.getAttempts(),
                        saga.getState());
            }
            commands.sendCommandFor(saga, now);
            log.info(
                    "Saga du client {} republiée en {} (tentative {})",
                    saga.getCustomerId(),
                    saga.getState(),
                    saga.getAttempts());
        }
    }
}
