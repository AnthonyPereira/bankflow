package com.bankflow.notification.application.notification;

import com.bankflow.notification.application.notification.exception.NotificationNotFoundException;
import com.bankflow.notification.domain.contact.CustomerContact;
import com.bankflow.notification.domain.contact.CustomerContactRepository;
import com.bankflow.notification.domain.notification.AdminInbox;
import com.bankflow.notification.domain.notification.Notification;
import com.bankflow.notification.domain.notification.NotificationRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lecture et marquage « lu » des notifications du client connecté. */
@Service
@Transactional(readOnly = true)
public class NotificationQueryService {

    private final NotificationRepository notifications;
    private final CustomerContactRepository contacts;
    private final Clock clock;

    NotificationQueryService(
            NotificationRepository notifications, CustomerContactRepository contacts, Clock clock) {
        this.notifications = notifications;
        this.contacts = contacts;
        this.clock = clock;
    }

    /**
     * Retrouve le client d'un utilisateur ; absent tant que son contact n'est pas arrivé. Les
     * boîtes de réception des administrateurs sont prises telles quelles.
     */
    public Optional<UUID> findCustomerId(UUID userId) {
        if (AdminInbox.isInbox(userId)) {
            return Optional.of(userId);
        }
        return contacts.findByUserId(userId).map(CustomerContact::getCustomerId);
    }

    /** Notifications du client, la plus récente d'abord ; page vide si le client est inconnu. */
    public Page<Notification> list(UUID userId, int page, int size) {
        var pageable = PageRequest.of(page, size);
        return findCustomerId(userId)
                .map(customerId ->
                        notifications.findByCustomerIdOrderByCreatedAtDescIdDesc(
                                customerId, pageable))
                .orElseGet(() -> Page.empty(pageable));
    }

    /** Nombre de notifications non lues ; 0 si le client est inconnu. */
    public long countUnread(UUID userId) {
        return findCustomerId(userId)
                .map(notifications::countByCustomerIdAndReadAtIsNull)
                .orElse(0L);
    }

    /** Marque une notification comme lue (idempotent). */
    @Transactional
    public void markRead(UUID userId, UUID notificationId) {
        var customerId = findCustomerId(userId).orElseThrow(NotificationNotFoundException::new);
        notifications
                .findByIdAndCustomerId(notificationId, customerId)
                .orElseThrow(NotificationNotFoundException::new)
                .markRead(now());
    }

    /** Marque toutes les notifications du client comme lues ; renvoie le nombre mises à jour. */
    @Transactional
    public int markAllRead(UUID userId) {
        return findCustomerId(userId)
                .map(customerId -> notifications.markAllRead(customerId, now()))
                .orElse(0);
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }
}
