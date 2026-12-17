package com.bankflow.auth.application.onboarding;

import com.bankflow.auth.application.event.ProcessedEventRecorder;
import com.bankflow.auth.domain.token.RefreshTokenRepository;
import com.bankflow.auth.domain.token.RevocationReason;
import com.bankflow.auth.domain.user.Role;
import com.bankflow.auth.domain.user.UserRepository;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Désactive l'utilisateur dont l'ouverture du compte n'a pas abouti ({@code OnboardingFailed},
 * ADR-008 § 2.6) et révoque ses refresh tokens. L'événement est dédupliqué sur {@code eventId} : un
 * message relivré n'a aucun second effet. Un compte de démonstration ou un administrateur n'est
 * jamais désactivé.
 */
@Service
public class OnboardingFailureService {

    static final String CONSUMER_NAME = "auth-service-onboarding-failures";

    private static final Logger log = LoggerFactory.getLogger(OnboardingFailureService.class);

    private final UserRepository users;
    private final RefreshTokenRepository tokens;
    private final ProcessedEventRecorder processedEvents;
    private final Clock clock;

    OnboardingFailureService(
            UserRepository users,
            RefreshTokenRepository tokens,
            ProcessedEventRecorder processedEvents,
            Clock clock) {
        this.users = users;
        this.tokens = tokens;
        this.processedEvents = processedEvents;
        this.clock = clock;
    }

    /**
     * Un événement déjà traité (même {@code eventId}) est acquitté sans effet. Un utilisateur
     * inconnu ou déjà désactivé est ignoré : l'événement est arrivé après coup.
     */
    @Transactional
    public void handle(UUID eventId, UUID sagaId, UUID userId) {
        if (!processedEvents.markProcessed(eventId, CONSUMER_NAME)) {
            log.info("OnboardingFailed {} déjà traité", eventId);
            return;
        }
        var user = users.findById(userId).orElse(null);
        if (user == null) {
            log.warn("OnboardingFailed {} pour un utilisateur inconnu", userId);
            return;
        }
        if (user.isDemo()) {
            log.info("OnboardingFailed ignoré (compte de démonstration)");
            return;
        }
        if (user.getRole() == Role.ROLE_ADMIN) {
            log.info("OnboardingFailed ignoré (compte administrateur)");
            return;
        }
        if (!user.isEnabled()) {
            log.info("OnboardingFailed pour un utilisateur déjà désactivé ({})", userId);
            return;
        }
        var now = clock.instant();
        user.disableForOnboardingFailure(now);
        tokens.revokeAllByUserId(userId, now, RevocationReason.ACCOUNT_DISABLED);
        log.info("Utilisateur {} désactivé : saga de bienvenue {} en échec", userId, sagaId);
    }
}
