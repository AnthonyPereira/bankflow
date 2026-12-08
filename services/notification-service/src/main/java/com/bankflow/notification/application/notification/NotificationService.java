package com.bankflow.notification.application.notification;

import com.bankflow.notification.application.event.ProcessedEventRecorder;
import com.bankflow.notification.application.notification.event.NotificationCreated;
import com.bankflow.notification.application.notification.model.BankingEvent;
import com.bankflow.notification.domain.notification.Notification;
import com.bankflow.notification.domain.notification.NotificationRepository;
import com.bankflow.notification.domain.notification.NotificationType;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Transforme un fait bancaire en notifications, une seule fois par événement. */
@Service
public class NotificationService {

    static final String CONSUMER_NAME = "notification-service";
    private static final String ADVISOR_MENTION = " Opération réalisée par votre conseiller.";

    private final ProcessedEventRecorder processedEvents;
    private final NotificationRepository notifications;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;

    NotificationService(
            ProcessedEventRecorder processedEvents,
            NotificationRepository notifications,
            ApplicationEventPublisher publisher,
            Clock clock) {
        this.processedEvents = processedEvents;
        this.notifications = notifications;
        this.publisher = publisher;
        this.clock = clock;
    }

    /** Enregistre les notifications d'un événement bancaire ; un événement déjà vu est ignoré. */
    @Transactional
    public void recordBankingEvent(BankingEvent event) {
        if (!processedEvents.markProcessed(event.eventId(), CONSUMER_NAME)) {
            return;
        }
        var now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        var created = new ArrayList<Notification>();
        switch (event.eventType()) {
            case "DepositCompleted" ->
                    created.add(
                            build(
                                    event,
                                    event.customerId(),
                                    NotificationType.DEPOSIT_COMPLETED,
                                    now));
            case "WithdrawalCompleted" ->
                    created.add(
                            build(
                                    event,
                                    event.customerId(),
                                    NotificationType.WITHDRAWAL_COMPLETED,
                                    now));
            case "TransferCompleted" -> {
                created.add(build(event, event.customerId(), NotificationType.TRANSFER_SENT, now));
                var destination = event.destinationCustomerId();
                if (destination != null && !destination.equals(event.customerId())) {
                    created.add(build(event, destination, NotificationType.TRANSFER_RECEIVED, now));
                }
            }
            default ->
                    throw new IllegalArgumentException(
                            "Type d'événement non géré : " + event.eventType());
        }
        notifications.saveAll(created);
        for (var notification : created) {
            publisher.publishEvent(
                    new NotificationCreated(notification.getId(), notification.getCustomerId()));
        }
    }

    private static Notification build(
            BankingEvent event, UUID customerId, NotificationType type, Instant now) {
        var amount = display(event.amount(), event.currency());
        var balance = display(event.balanceAfter(), event.currency());
        var subject =
                switch (type) {
                    case DEPOSIT_COMPLETED -> "Dépôt de " + amount + " effectué";
                    case WITHDRAWAL_COMPLETED -> "Retrait de " + amount + " effectué";
                    case TRANSFER_SENT -> "Virement de " + amount + " envoyé";
                    case TRANSFER_RECEIVED -> "Virement de " + amount + " reçu";
                };
        var content =
                switch (type) {
                    case DEPOSIT_COMPLETED ->
                            "Un dépôt de "
                                    + amount
                                    + " a été crédité sur votre compte. Nouveau solde : "
                                    + balance
                                    + ".";
                    case WITHDRAWAL_COMPLETED ->
                            "Un retrait de "
                                    + amount
                                    + " a été débité de votre compte. Nouveau solde : "
                                    + balance
                                    + ".";
                    case TRANSFER_SENT -> "Votre virement de " + amount + " a été exécuté.";
                    case TRANSFER_RECEIVED -> "Vous avez reçu un virement de " + amount + ".";
                };
        if ("ADMIN".equals(event.performedByRole()) && type != NotificationType.TRANSFER_RECEIVED) {
            content += ADVISOR_MENTION;
        }
        return Notification.createPending(customerId, event.eventId(), type, subject, content, now);
    }

    /** Montant avec la virgule décimale, suivi de la devise (« 150,00 EUR »). */
    private static String display(String amount, String currency) {
        return amount == null ? "" : amount.replace('.', ',') + " " + currency;
    }
}
