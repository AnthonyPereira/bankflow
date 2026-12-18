package com.bankflow.notification.application.notification;

import com.bankflow.notification.application.event.ProcessedEventRecorder;
import com.bankflow.notification.application.notification.event.NotificationCreated;
import com.bankflow.notification.application.notification.model.BankingEvent;
import com.bankflow.notification.application.notification.model.FraudAlert;
import com.bankflow.notification.domain.contact.CustomerContact;
import com.bankflow.notification.domain.contact.CustomerContactRepository;
import com.bankflow.notification.domain.notification.AdminInbox;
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
    private final CustomerContactRepository contacts;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;

    NotificationService(
            ProcessedEventRecorder processedEvents,
            NotificationRepository notifications,
            CustomerContactRepository contacts,
            ApplicationEventPublisher publisher,
            Clock clock) {
        this.processedEvents = processedEvents;
        this.notifications = notifications;
        this.contacts = contacts;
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
                var sourceType =
                        event.reviewed()
                                ? NotificationType.TRANSFER_VALIDATED
                                : NotificationType.TRANSFER_SENT;
                created.add(build(event, event.customerId(), sourceType, now));
                var destination = event.destinationCustomerId();
                if (destination != null && !destination.equals(event.customerId())) {
                    created.add(build(event, destination, NotificationType.TRANSFER_RECEIVED, now));
                }
            }
            case "TransferReviewRequested" ->
                    created.add(
                            build(
                                    event,
                                    event.customerId(),
                                    NotificationType.TRANSFER_PENDING_REVIEW,
                                    now));
            case "TransferRejected" ->
                    created.add(
                            build(
                                    event,
                                    event.customerId(),
                                    NotificationType.TRANSFER_REJECTED,
                                    now));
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

    /** Contenus du client pour chaque règle de fraude, suivis du conseil de contacter l'agent. */
    private static String fraudClientContent(String ruleCode) {
        var content =
                switch (ruleCode == null ? "" : ruleCode) {
                    case "HIGH_AMOUNT" ->
                            "Un virement d'un montant élevé a été signalé et attend la validation"
                                    + " de votre conseiller.";
                    case "RAPID_SUCCESSION" ->
                            "Plusieurs opérations ont été effectuées en très peu de temps sur vos"
                                    + " comptes.";
                    case "CUMULATIVE_AMOUNT" ->
                            "Le montant cumulé de vos opérations sur 24 heures est élevé.";
                    default ->
                            throw new IllegalArgumentException(
                                    "Règle de fraude inconnue : " + ruleCode);
                };
        return content + " Si vous n'en êtes pas à l'origine, contactez votre conseiller.";
    }

    /**
     * Enregistre les notifications d'une alerte de fraude, une seule fois par événement : une pour
     * le client, une pour la boîte commune des administrateurs, et une pour l'administrateur de
     * démonstration si le client en est un.
     */
    @Transactional
    public void recordFraudAlert(FraudAlert alert) {
        if (!processedEvents.markProcessed(alert.eventId(), CONSUMER_NAME)) {
            return;
        }
        var now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        var created = new ArrayList<Notification>();
        created.add(
                Notification.createPending(
                        alert.customerId(),
                        alert.eventId(),
                        NotificationType.FRAUD_ALERT,
                        "Alerte de sécurité sur votre compte",
                        fraudClientContent(alert.ruleCode()),
                        now));
        created.add(adminFraudAlert(AdminInbox.ALL, alert, now));
        // L'administrateur de démonstration ne voit que les clients de démonstration
        if (contacts.findById(alert.customerId()).map(CustomerContact::isDemo).orElse(false)) {
            created.add(adminFraudAlert(AdminInbox.DEMO, alert, now));
        }
        notifications.saveAll(created);
        for (var notification : created) {
            publisher.publishEvent(
                    new NotificationCreated(notification.getId(), notification.getCustomerId()));
        }
    }

    private static Notification adminFraudAlert(UUID inbox, FraudAlert alert, Instant now) {
        return Notification.createPending(
                inbox,
                alert.eventId(),
                NotificationType.ADMIN_FRAUD_ALERT,
                "Alerte de fraude à examiner",
                alert.description(),
                now);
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
                    case TRANSFER_PENDING_REVIEW ->
                            "Virement de " + amount + " en attente de validation";
                    // Le motif peut atteindre 280 caractères : il ne tient pas dans le sujet
                    case TRANSFER_REJECTED -> "Virement de " + amount + " refusé";
                    case TRANSFER_VALIDATED -> "Virement de " + amount + " validé et envoyé";
                    case FRAUD_ALERT -> "Alerte de sécurité sur votre compte";
                    case ADMIN_FRAUD_ALERT -> "Alerte de fraude à examiner";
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
                    case TRANSFER_PENDING_REVIEW ->
                            "Un virement de "
                                    + amount
                                    + " est en attente de validation par votre conseiller.";
                    case TRANSFER_REJECTED -> rejectedContent(event, amount);
                    case TRANSFER_VALIDATED ->
                            "Votre virement de "
                                    + amount
                                    + " a été validé par votre conseiller et envoyé.";
                    case FRAUD_ALERT -> fraudClientContent(event.reasonCode());
                    // La description de l'alerte est portée par le motif du fait bancaire
                    case ADMIN_FRAUD_ALERT -> event.reason() == null ? "" : event.reason();
                };
        if ("ADMIN".equals(event.performedByRole()) && mentionAllowed(type)) {
            content += ADVISOR_MENTION;
        }
        return Notification.createPending(customerId, event.eventId(), type, subject, content, now);
    }

    /** Les nouveaux textes citent déjà le conseiller quand il intervient. */
    private static boolean mentionAllowed(NotificationType type) {
        return type == NotificationType.DEPOSIT_COMPLETED
                || type == NotificationType.WITHDRAWAL_COMPLETED
                || type == NotificationType.TRANSFER_SENT;
    }

    private static String rejectedContent(BankingEvent event, String amount) {
        return switch (event.reasonCode() == null ? "" : event.reasonCode()) {
            case "DESTINATION_ACCOUNT_CLOSED" ->
                    "Votre virement de "
                            + amount
                            + " a été refusé car le compte du bénéficiaire est clôturé."
                            + " Les fonds retenus vous ont été rendus.";
            case "CUSTOMER_SUSPENDED" ->
                    "Votre virement de "
                            + amount
                            + " a été refusé car votre compte est suspendu."
                            + " Les fonds retenus vous ont été rendus.";
            case "REVIEW_REJECTED" ->
                    event.reason() == null
                            ? "Votre virement de "
                                    + amount
                                    + " a été refusé par votre conseiller."
                                    + " Les fonds retenus vous ont été rendus."
                            : "Votre virement de "
                                    + amount
                                    + " a été refusé par votre conseiller : "
                                    + event.reason()
                                    + ". Les fonds retenus vous ont été rendus.";
            default ->
                    "Votre virement de "
                            + amount
                            + " a été refusé. Les fonds retenus vous ont été rendus.";
        };
    }

    /** Montant avec la virgule décimale, suivi de la devise (« 150,00 EUR »). */
    private static String display(String amount, String currency) {
        return amount == null ? "" : amount.replace('.', ',') + " " + currency;
    }
}
