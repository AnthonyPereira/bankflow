package com.bankflow.auth.application.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bankflow.auth.application.event.ProcessedEventRecorder;
import com.bankflow.auth.domain.token.RefreshTokenRepository;
import com.bankflow.auth.domain.token.RevocationReason;
import com.bankflow.auth.domain.user.Role;
import com.bankflow.auth.domain.user.User;
import com.bankflow.auth.domain.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class OnboardingFailureServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final ProcessedEventRecorder processedEvents = mock(ProcessedEventRecorder.class);
    private final OnboardingFailureService service =
            new OnboardingFailureService(
                    users, tokens, processedEvents, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void unEchecDOnboardingDesactiveLUtiisateurEtRevoqueSesJetons() {
        var user = User.register("client@bankflow.test", "{bcrypt}hash", Role.ROLE_CLIENT, NOW);
        var eventId = UUID.randomUUID();
        when(processedEvents.markProcessed(eventId, OnboardingFailureService.CONSUMER_NAME))
                .thenReturn(true);
        when(users.findById(user.getId())).thenReturn(Optional.of(user));

        service.handle(eventId, UUID.randomUUID(), user.getId());

        assertThat(user.isEnabled()).isFalse();
        assertThat(user.isDisabledForOnboardingFailure()).isTrue();
        verify(tokens).revokeAllByUserId(user.getId(), NOW, RevocationReason.ACCOUNT_DISABLED);
    }

    @Test
    void unEvementDejaTraiteNeFaitRien() {
        var eventId = UUID.randomUUID();
        when(processedEvents.markProcessed(eventId, OnboardingFailureService.CONSUMER_NAME))
                .thenReturn(false);

        service.handle(eventId, UUID.randomUUID(), UUID.randomUUID());

        verify(users, never()).findById(any());
        verify(tokens, never()).revokeAllByUserId(any(), any(), any());
    }

    @Test
    void unUtilisateurInconnuEstIgnore() {
        var eventId = UUID.randomUUID();
        when(processedEvents.markProcessed(eventId, OnboardingFailureService.CONSUMER_NAME))
                .thenReturn(true);
        when(users.findById(any(UUID.class))).thenReturn(Optional.empty());

        service.handle(eventId, UUID.randomUUID(), UUID.randomUUID());

        verify(tokens, never()).revokeAllByUserId(any(), any(), any());
    }

    @Test
    void unCompteDeDemonstrationOuUnAdministrateurNestJamaisDesactive() {
        var demo = User.registerDemo("demo@bankflow.test", "{bcrypt}hash", Role.ROLE_CLIENT, NOW);
        var admin = User.register("admin@bankflow.test", "{bcrypt}hash", Role.ROLE_ADMIN, NOW);
        when(processedEvents.markProcessed(any(UUID.class), any())).thenReturn(true);
        when(users.findById(demo.getId())).thenReturn(Optional.of(demo));
        when(users.findById(admin.getId())).thenReturn(Optional.of(admin));

        service.handle(UUID.randomUUID(), UUID.randomUUID(), demo.getId());
        service.handle(UUID.randomUUID(), UUID.randomUUID(), admin.getId());

        assertThat(demo.isEnabled()).isTrue();
        assertThat(admin.isEnabled()).isTrue();
        verify(tokens, never()).revokeAllByUserId(any(), any(), any());
    }

    @Test
    void unCompteDejaDesactiveEstIgnore() {
        var user = User.register("client@bankflow.test", "{bcrypt}hash", Role.ROLE_CLIENT, NOW);
        user.disable(NOW.minusSeconds(60));
        when(processedEvents.markProcessed(any(UUID.class), any())).thenReturn(true);
        when(users.findById(user.getId())).thenReturn(Optional.of(user));

        service.handle(UUID.randomUUID(), UUID.randomUUID(), user.getId());

        assertThat(user.isDisabledForOnboardingFailure()).isFalse();
        verify(tokens, never()).revokeAllByUserId(any(), any(), any());
    }

    @Test
    void unCompteVerrouilleTemporairementEstBienDesactive() {
        var user = User.register("client@bankflow.test", "{bcrypt}hash", Role.ROLE_CLIENT, NOW);
        ReflectionTestUtils.setField(user, "lockedUntil", NOW.plusSeconds(60));
        when(processedEvents.markProcessed(any(UUID.class), any())).thenReturn(true);
        when(users.findById(user.getId())).thenReturn(Optional.of(user));

        service.handle(UUID.randomUUID(), UUID.randomUUID(), user.getId());

        assertThat(user.isDisabledForOnboardingFailure()).isTrue();
        verify(tokens).revokeAllByUserId(user.getId(), NOW, RevocationReason.ACCOUNT_DISABLED);
    }
}
