package com.bankflow.notification.api.notification;

import com.bankflow.notification.api.notification.dto.NotificationResponse;
import com.bankflow.notification.api.notification.exception.TooManyStreamsException;
import com.bankflow.notification.api.notification.exception.TooManyUserStreamsException;
import com.bankflow.notification.application.notification.event.NotificationCreated;
import com.bankflow.notification.domain.contact.CustomerContact;
import com.bankflow.notification.domain.contact.CustomerContactRepository;
import com.bankflow.notification.domain.notification.AdminInbox;
import com.bankflow.notification.domain.notification.NotificationRepository;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Registre des flux SSE ouverts, par utilisateur. Plusieurs flux par utilisateur sont permis (le
 * compte de démonstration est partagé), mais le nombre total est plafonné.
 */
@Component
class NotificationStreams {

    private static final Logger log = LoggerFactory.getLogger(NotificationStreams.class);
    private static final Duration MIN_TIMEOUT = Duration.ofSeconds(1);

    private final Map<UUID, Set<SseEmitter>> streams = new ConcurrentHashMap<>();
    private final AtomicInteger openCount = new AtomicInteger();
    private final NotificationRepository notifications;
    private final CustomerContactRepository contacts;
    private final Clock clock;
    private final Duration maxDuration;
    private final int maxConnections;
    private final int maxStreamsPerUser;

    NotificationStreams(
            NotificationRepository notifications,
            CustomerContactRepository contacts,
            Clock clock,
            @Value("${bankflow.notifications.stream.max-duration:30m}") Duration maxDuration,
            @Value("${bankflow.notifications.stream.max-connections:500}") int maxConnections,
            @Value("${bankflow.notifications.stream.max-per-user:5}") int maxStreamsPerUser) {
        this.notifications = notifications;
        this.contacts = contacts;
        this.clock = clock;
        this.maxDuration = maxDuration;
        this.maxConnections = maxConnections;
        this.maxStreamsPerUser = maxStreamsPerUser;
    }

    /**
     * Ouvre un flux pour l'utilisateur. Il se ferme au plus tard à l'expiration du jeton : le
     * client se reconnecte alors avec un jeton neuf.
     */
    SseEmitter open(UUID userId, Instant tokenExpiresAt) {
        var emitter = new SseEmitter(computeTimeout(tokenExpiresAt).toMillis());
        // Contrôle et ajout faits d'un seul tenant dans compute : sans lui, deux ouvertures
        // simultanées du même compte (le compte de démonstration a un mot de passe public)
        // dépasseraient toutes deux le plafond par utilisateur
        var refusal = new AtomicReference<RuntimeException>();
        streams.compute(
                userId,
                (key, emitters) -> {
                    Set<SseEmitter> set =
                            Objects.requireNonNullElseGet(
                                    emitters, ConcurrentHashMap::<SseEmitter>newKeySet);
                    if (set.size() >= maxStreamsPerUser) {
                        refusal.set(new TooManyUserStreamsException());
                        return emitters;
                    }
                    if (openCount.incrementAndGet() > maxConnections) {
                        openCount.decrementAndGet();
                        refusal.set(new TooManyStreamsException());
                        return emitters;
                    }
                    set.add(emitter);
                    return set;
                });
        if (refusal.get() != null) {
            throw refusal.get();
        }
        emitter.onCompletion(() -> remove(userId, emitter));
        emitter.onTimeout(() -> remove(userId, emitter));
        emitter.onError(error -> remove(userId, emitter));
        // Pousse les en-têtes tout de suite, pour que le client sache le flux ouvert
        send(userId, emitter, SseEmitter.event().name("ready").data("{}"));
        return emitter;
    }

    /**
     * Envoie un commentaire à chaque flux, pour ne pas dépasser le délai de lecture de la Gateway.
     */
    @Scheduled(fixedDelayString = "${bankflow.notifications.stream.heartbeat:25s}")
    void sendHeartbeats() {
        streams.forEach((userId, emitters) ->
                emitters.forEach(
                        emitter -> send(userId, emitter, SseEmitter.event().comment("ping"))));
    }

    /** Pousse la notification aux flux de son client, une fois la transaction validée. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onNotificationCreated(NotificationCreated event) {
        try {
            // Les boîtes admin n'ont pas de contact : la clé des flux est leur identifiant
            var userId =
                    AdminInbox.isInbox(event.customerId())
                            ? event.customerId()
                            : contacts.findById(event.customerId())
                                    .map(CustomerContact::getUserId)
                                    .orElse(null);
            var emitters = userId == null ? null : streams.get(userId);
            if (emitters == null || emitters.isEmpty()) {
                return;
            }
            var notification = notifications.findById(event.notificationId()).orElse(null);
            if (notification == null) {
                return;
            }
            var response = NotificationResponse.from(notification);
            var id = notification.getId().toString();
            for (var emitter : emitters) {
                send(
                        userId,
                        emitter,
                        SseEmitter.event()
                                .name("notification")
                                .id(id)
                                .data(response, MediaType.APPLICATION_JSON));
            }
        } catch (RuntimeException exception) {
            log.warn(
                    "Diffusion de la notification {} impossible : {}",
                    event.notificationId(),
                    exception.getClass().getSimpleName());
        }
    }

    int openStreams() {
        return openCount.get();
    }

    Collection<SseEmitter> emittersOf(UUID userId) {
        return Objects.requireNonNullElse(streams.get(userId), Set.of());
    }

    private Duration computeTimeout(Instant tokenExpiresAt) {
        var timeout = maxDuration;
        if (tokenExpiresAt != null) {
            var remaining = Duration.between(Instant.now(clock), tokenExpiresAt);
            if (remaining.compareTo(timeout) < 0) {
                timeout = remaining;
            }
        }
        return timeout.compareTo(MIN_TIMEOUT) < 0 ? MIN_TIMEOUT : timeout;
    }

    private void send(UUID userId, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException exception) {
            log.debug("Flux de notifications fermé par le client");
            remove(userId, emitter);
            try {
                emitter.completeWithError(exception);
            } catch (RuntimeException ignored) {
                log.debug("Flux déjà terminé");
            }
        }
    }

    private void remove(UUID userId, SseEmitter emitter) {
        streams.computeIfPresent(
                userId,
                (key, emitters) -> {
                    if (emitters.remove(emitter)) {
                        openCount.decrementAndGet();
                    }
                    return emitters.isEmpty() ? null : emitters;
                });
    }
}
