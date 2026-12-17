package com.bankflow.notification.api.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bankflow.notification.api.notification.exception.TooManyStreamsException;
import com.bankflow.notification.api.notification.exception.TooManyUserStreamsException;
import com.bankflow.notification.application.notification.event.NotificationCreated;
import com.bankflow.notification.domain.contact.CustomerContact;
import com.bankflow.notification.domain.contact.CustomerContactRepository;
import com.bankflow.notification.domain.notification.Notification;
import com.bankflow.notification.domain.notification.NotificationRepository;
import com.bankflow.notification.domain.notification.NotificationType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class NotificationStreamsTests {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final CustomerContactRepository contacts = mock(CustomerContactRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private NotificationStreams streams(int maxConnections) {
        return new NotificationStreams(
                notifications, contacts, clock, Duration.ofMinutes(30), maxConnections, 5);
    }

    @Test
    void unUtilisateurNePeutPasDepasserCinqFlux() {
        var streams = streams(10);
        var userId = UUID.randomUUID();

        for (int i = 0; i < 5; i++) {
            streams.open(userId, NOW.plusSeconds(600));
        }
        assertThatThrownBy(() -> streams.open(userId, NOW.plusSeconds(600)))
                .isInstanceOf(TooManyUserStreamsException.class)
                .hasMessage("Trop de flux ouverts pour cet utilisateur");
        assertThat(streams.openStreams()).isEqualTo(5);

        // Un autre utilisateur n'est pas concerné par le plafond
        assertThat(streams.open(UUID.randomUUID(), NOW.plusSeconds(600))).isNotNull();
    }

    @Test
    void desOuverturesSimultaneesDuMemeCompteNeDepassentPasLePlafond() throws Exception {
        var streams = streams(50);
        var userId = UUID.randomUUID();
        var accepted = new AtomicInteger();
        var refused = new AtomicInteger();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 12; i++) {
                executor.submit(() -> {
                    try {
                        streams.open(userId, NOW.plusSeconds(600));
                        accepted.incrementAndGet();
                    } catch (TooManyUserStreamsException exception) {
                        refused.incrementAndGet();
                    }
                    return null;
                });
            }
        }

        assertThat(accepted.get()).isEqualTo(5);
        assertThat(refused.get()).isEqualTo(7);
        assertThat(streams.openStreams()).isEqualTo(5);
        assertThat(streams.emittersOf(userId)).hasSize(5);
    }

    @Test
    void auDelaDuPlafondLOuvertureEstRefuseEtUnFluxFermeLibereUnePlace() {
        var streams = streams(2);
        var first = streams.open(UUID.randomUUID(), NOW.plusSeconds(600));
        streams.open(UUID.randomUUID(), NOW.plusSeconds(600));

        assertThatThrownBy(() -> streams.open(UUID.randomUUID(), NOW.plusSeconds(600)))
                .isInstanceOf(TooManyStreamsException.class)
                .hasMessage("Trop de flux de notifications ouverts.");
        assertThat(streams.openStreams()).isEqualTo(2);

        first.complete();
        // Sans conteneur web, le rappel de fin n'est pas déclenché : le battement retire le flux
        streams.sendHeartbeats();

        assertThat(streams.openStreams()).isEqualTo(1);
        assertThat(streams.open(UUID.randomUUID(), NOW.plusSeconds(600))).isNotNull();
    }

    @Test
    void leDelaiEstBorneParLExpirationDuJetonEtParLaDureeMaximale() {
        var streams = streams(10);

        assertThat(streams.open(UUID.randomUUID(), NOW.plusSeconds(90)).getTimeout())
                .isEqualTo(90_000L);
        assertThat(streams.open(UUID.randomUUID(), NOW.plus(Duration.ofHours(2))).getTimeout())
                .isEqualTo(Duration.ofMinutes(30).toMillis());
        assertThat(streams.open(UUID.randomUUID(), null).getTimeout())
                .isEqualTo(Duration.ofMinutes(30).toMillis());
        assertThat(streams.open(UUID.randomUUID(), NOW.minusSeconds(5)).getTimeout())
                .isEqualTo(1_000L);
    }

    @Test
    void lePlusieursFluxParUtilisateurSontPermis() {
        var streams = streams(10);
        var userId = UUID.randomUUID();

        streams.open(userId, NOW.plusSeconds(60));
        streams.open(userId, NOW.plusSeconds(60));

        assertThat(streams.emittersOf(userId)).hasSize(2);
        assertThat(streams.emittersOf(UUID.randomUUID())).isEmpty();
    }

    @Test
    void leBattementRetireUnFluxEnErreurEtGardeLesAutres() {
        var streams = streams(10);
        var userId = UUID.randomUUID();
        var broken = streams.open(userId, NOW.plusSeconds(60));
        var healthy = streams.open(userId, NOW.plusSeconds(60));
        broken.complete();

        streams.sendHeartbeats();

        assertThat(streams.emittersOf(userId)).containsExactly(healthy);
        assertThat(streams.openStreams()).isEqualTo(1);
    }

    @Test
    void laDiffusionIgnoreUnContactAbsentSansUserIdOuSansFluxOuUneNotificationDisparue() {
        var streams = streams(10);
        var customerId = UUID.randomUUID();
        var event = new NotificationCreated(UUID.randomUUID(), customerId);

        // Contact absent
        when(contacts.findById(customerId)).thenReturn(Optional.empty());
        streams.onNotificationCreated(event);

        // Contact sans userId
        var withoutUser = mock(CustomerContact.class);
        when(contacts.findById(customerId)).thenReturn(Optional.of(withoutUser));
        streams.onNotificationCreated(event);

        // userId sans flux ouvert
        var userId = UUID.randomUUID();
        var contact = mock(CustomerContact.class);
        when(contact.getUserId()).thenReturn(userId);
        when(contacts.findById(customerId)).thenReturn(Optional.of(contact));
        streams.onNotificationCreated(event);

        // Flux ouvert mais notification disparue
        streams.open(userId, NOW.plusSeconds(60));
        when(notifications.findById(event.notificationId())).thenReturn(Optional.empty());
        streams.onNotificationCreated(event);

        assertThat(streams.emittersOf(userId)).hasSize(1);
    }

    @Test
    void laDiffusionEnvoieAuxFluxEtNeLeveJamaisUneErreur() {
        var streams = streams(10);
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var contact = mock(CustomerContact.class);
        when(contact.getUserId()).thenReturn(userId);
        when(contacts.findById(customerId)).thenReturn(Optional.of(contact));
        var notification =
                Notification.createPending(
                        customerId,
                        UUID.randomUUID(),
                        NotificationType.DEPOSIT_COMPLETED,
                        "Sujet",
                        "Contenu",
                        NOW);
        when(notifications.findById(notification.getId())).thenReturn(Optional.of(notification));
        var healthy = streams.open(userId, NOW.plusSeconds(60));
        var broken = streams.open(userId, NOW.plusSeconds(60));
        broken.complete();

        streams.onNotificationCreated(new NotificationCreated(notification.getId(), customerId));

        assertThat(streams.emittersOf(userId)).containsExactly(healthy);

        // Une erreur du dépôt est journalisée sans être propagée
        when(contacts.findById(customerId)).thenThrow(new IllegalStateException("base"));
        streams.onNotificationCreated(new NotificationCreated(notification.getId(), customerId));
    }
}
