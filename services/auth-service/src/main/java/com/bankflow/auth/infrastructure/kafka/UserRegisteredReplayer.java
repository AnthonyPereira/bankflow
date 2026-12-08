package com.bankflow.auth.infrastructure.kafka;

import com.bankflow.auth.application.outbox.AuthEvents;
import com.bankflow.auth.domain.user.UserRepository;
import com.bankflow.auth.domain.user.event.UserRegistered;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Remet {@code UserRegistered} dans l'outbox pour tous les utilisateurs à chaque démarrage.
 *
 * <p>Ce rejeu est un rattrapage : il couvre les comptes créés sans événement (comptes seedés,
 * comptes antérieurs à la MVP 2) et amorce les projections en aval quand les topics ont expiré. Les
 * consommateurs sont idempotents sur la clé métier ({@code userId}) : recevoir un événement déjà
 * traité ne change rien.
 *
 * <p>Il démarre sur {@link ApplicationReadyEvent}, donc après les seeders (leurs comptes sont
 * inclus), et dans un thread virtuel dédié : il ne retarde ni la disponibilité de l'application ni
 * son healthcheck. Les événements sont écrits dans l'outbox, une transaction par page ; c'est le
 * publisher de l'outbox qui les envoie à Kafka et les retente en cas de panne. Il se désactive avec
 * {@code bankflow.events.replay-on-startup=false}.
 */
@Component
class UserRegisteredReplayer {

    static final int DEFAULT_PAGE_SIZE = 100;

    private static final Logger log = LoggerFactory.getLogger(UserRegisteredReplayer.class);
    private static final Sort ORDER_BY_CREATION = Sort.by("createdAt", "id");

    private final UserRepository users;
    private final AuthEvents events;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final int pageSize;

    @Autowired
    UserRegisteredReplayer(
            UserRepository users,
            AuthEvents events,
            PlatformTransactionManager transactionManager,
            @Value("${bankflow.events.replay-on-startup:true}") boolean enabled) {
        this(users, events, transactionManager, enabled, DEFAULT_PAGE_SIZE);
    }

    UserRegisteredReplayer(
            UserRepository users,
            AuthEvents events,
            PlatformTransactionManager transactionManager,
            boolean enabled,
            int pageSize) {
        this.users = users;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.enabled = enabled;
        this.pageSize = pageSize;
    }

    @EventListener(ApplicationReadyEvent.class)
    void startReplay() {
        if (!enabled) {
            log.info("Rejeu de UserRegistered désactivé");
            return;
        }
        Thread.ofVirtual().name("user-registered-replay").start(this::replaySafely);
    }

    /** Rejoue tous les utilisateurs sans jamais lever : une erreur est journalisée. */
    void replaySafely() {
        try {
            replayAll();
        } catch (RuntimeException exception) {
            log.error("Rejeu de UserRegistered interrompu", exception);
        }
    }

    /** Écrit les utilisateurs dans l'outbox page par page et renvoie leur nombre. */
    int replayAll() {
        var written = 0;
        var pageNumber = 0;
        Page page;
        do {
            page = writePage(pageNumber++);
            written += page.count();
        } while (page.hasNext());
        log.info("UserRegistered mis en outbox pour {} utilisateurs", written);
        return written;
    }

    private Page writePage(int pageNumber) {
        return Objects.requireNonNull(
                transaction.execute(status -> {
                    var slice =
                            users.findAllBy(
                                    PageRequest.of(pageNumber, pageSize, ORDER_BY_CREATION));
                    slice.forEach(user ->
                            events.userRegistered(
                                    new UserRegistered(
                                            user.getId(),
                                            user.getEmail(),
                                            user.isDemo(),
                                            user.getRole(),
                                            user.getCreatedAt())));
                    return new Page(slice.getNumberOfElements(), slice.hasNext());
                }));
    }

    private record Page(int count, boolean hasNext) {}
}
