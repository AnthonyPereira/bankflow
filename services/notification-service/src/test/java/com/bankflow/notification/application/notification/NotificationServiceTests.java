package com.bankflow.notification.application.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bankflow.notification.application.event.ProcessedEventRecorder;
import com.bankflow.notification.application.notification.event.NotificationCreated;
import com.bankflow.notification.application.notification.model.BankingEvent;
import com.bankflow.notification.domain.contact.CustomerContactRepository;
import com.bankflow.notification.domain.notification.Notification;
import com.bankflow.notification.domain.notification.NotificationRepository;
import com.bankflow.notification.domain.notification.NotificationStatus;
import com.bankflow.notification.domain.notification.NotificationType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

class NotificationServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final ProcessedEventRecorder processedEvents = mock(ProcessedEventRecorder.class);
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final CustomerContactRepository contacts = mock(CustomerContactRepository.class);
    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private NotificationService service;

    @BeforeEach
    void setUp() {
        when(processedEvents.markProcessed(any(), any())).thenReturn(true);
        service =
                new NotificationService(
                        processedEvents,
                        repository,
                        contacts,
                        publisher,
                        Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void unDepotCreeUneNotificationAvecLeSoldeEtLesMontantsEnVirgule() {
        var customer = UUID.randomUUID();

        service.recordBankingEvent(operation("DepositCompleted", "CLIENT", customer));

        var saved = savedNotifications();
        assertThat(saved).hasSize(1);
        var notification = saved.getFirst();
        assertThat(notification.getType()).isEqualTo(NotificationType.DEPOSIT_COMPLETED);
        assertThat(notification.getCustomerId()).isEqualTo(customer);
        assertThat(notification.getStatus()).isEqualTo(NotificationStatus.PENDING);
        assertThat(notification.getSubject()).isEqualTo("Dépôt de 150,00 EUR effectué");
        assertThat(notification.getContent())
                .isEqualTo(
                        "Un dépôt de 150,00 EUR a été crédité sur votre compte."
                                + " Nouveau solde : 650,00 EUR.");
        verify(publisher).publishEvent(new NotificationCreated(notification.getId(), customer));
    }

    @Test
    void unRetraitCreeUneNotificationDeRetrait() {
        service.recordBankingEvent(operation("WithdrawalCompleted", "CLIENT", UUID.randomUUID()));

        var notification = savedNotifications().getFirst();
        assertThat(notification.getType()).isEqualTo(NotificationType.WITHDRAWAL_COMPLETED);
        assertThat(notification.getSubject()).isEqualTo("Retrait de 150,00 EUR effectué");
        assertThat(notification.getContent())
                .isEqualTo(
                        "Un retrait de 150,00 EUR a été débité de votre compte."
                                + " Nouveau solde : 650,00 EUR.");
    }

    @Test
    void unVirementNotifieLEmetteurEtLeBeneficiaire() {
        var source = UUID.randomUUID();
        var destination = UUID.randomUUID();

        service.recordBankingEvent(transfer("CLIENT", source, destination));

        var saved = savedNotifications();
        assertThat(saved).hasSize(2);
        var sent = saved.get(0);
        assertThat(sent.getType()).isEqualTo(NotificationType.TRANSFER_SENT);
        assertThat(sent.getCustomerId()).isEqualTo(source);
        assertThat(sent.getSubject()).isEqualTo("Virement de 20,50 EUR envoyé");
        assertThat(sent.getContent()).isEqualTo("Votre virement de 20,50 EUR a été exécuté.");
        var received = saved.get(1);
        assertThat(received.getType()).isEqualTo(NotificationType.TRANSFER_RECEIVED);
        assertThat(received.getCustomerId()).isEqualTo(destination);
        assertThat(received.getSubject()).isEqualTo("Virement de 20,50 EUR reçu");
        assertThat(received.getContent()).isEqualTo("Vous avez reçu un virement de 20,50 EUR.");
        verify(publisher, times(2)).publishEvent(any(NotificationCreated.class));
    }

    @Test
    void lAdministrateurEstMentionneSaufPourLeBeneficiaire() {
        var source = UUID.randomUUID();

        service.recordBankingEvent(transfer("ADMIN", source, UUID.randomUUID()));

        var saved = savedNotifications();
        assertThat(saved.get(0).getContent()).endsWith(" Opération réalisée par votre conseiller.");
        assertThat(saved.get(1).getContent()).doesNotContain("conseiller");
    }

    @Test
    void uneOperationDeConseillerEstMentionneeSurUnDepot() {
        service.recordBankingEvent(operation("DepositCompleted", "ADMIN", UUID.randomUUID()));

        assertThat(savedNotifications().getFirst().getContent())
                .endsWith("Nouveau solde : 650,00 EUR. Opération réalisée par votre conseiller.");
    }

    @Test
    void unVirementEntreComptesDUnMemeClientNeCreeQuUneNotification() {
        var customer = UUID.randomUUID();

        service.recordBankingEvent(transfer("CLIENT", customer, customer));

        var saved = savedNotifications();
        assertThat(saved).hasSize(1);
        assertThat(saved.getFirst().getType()).isEqualTo(NotificationType.TRANSFER_SENT);
    }

    @Test
    void uneDemandeDeRevueNotifieLEmetteurEnAttenteDeValidation() {
        var source = UUID.randomUUID();

        service.recordBankingEvent(review("CLIENT", source));

        var saved = savedNotifications();
        assertThat(saved).hasSize(1);
        var notification = saved.getFirst();
        assertThat(notification.getType()).isEqualTo(NotificationType.TRANSFER_PENDING_REVIEW);
        assertThat(notification.getSubject())
                .isEqualTo("Virement de 6000,00 EUR en attente de validation");
        assertThat(notification.getContent())
                .isEqualTo(
                        "Un virement de 6000,00 EUR est en attente de validation"
                                + " par votre conseiller.");
    }

    @Test
    void unRefusDuConseillerMetLeMotifDansLeContenuEtPasDansLeSujet() {
        var source = UUID.randomUUID();

        service.recordBankingEvent(
                rejection("REVIEW_REJECTED", "Origine des fonds inconnue", source));

        var notification = savedNotifications().getFirst();
        assertThat(notification.getType()).isEqualTo(NotificationType.TRANSFER_REJECTED);
        assertThat(notification.getSubject()).isEqualTo("Virement de 6000,00 EUR refusé");
        assertThat(notification.getContent())
                .isEqualTo(
                        "Votre virement de 6000,00 EUR a été refusé par votre conseiller : Origine"
                                + " des fonds inconnue. Les fonds retenus vous ont été rendus.");
    }

    @Test
    void unSujetDeRefusResteCourtMemeAvecUnMotifDe280Caracteres() {
        var motif = "M".repeat(280);

        service.recordBankingEvent(rejection("REVIEW_REJECTED", motif, UUID.randomUUID()));

        var notification = savedNotifications().getFirst();
        assertThat(notification.getSubject()).isEqualTo("Virement de 6000,00 EUR refusé");
        assertThat(notification.getContent())
                .startsWith("Votre virement de 6000,00 EUR a été refusé par votre conseiller : ")
                .contains(motif);
    }

    @Test
    void unRefusSansMotifNEciteAucunMotif() {
        var source = UUID.randomUUID();

        service.recordBankingEvent(rejection("REVIEW_REJECTED", null, source));

        var notification = savedNotifications().getFirst();
        assertThat(notification.getSubject()).isEqualTo("Virement de 6000,00 EUR refusé");
        assertThat(notification.getContent())
                .isEqualTo(
                        "Votre virement de 6000,00 EUR a été refusé par votre conseiller."
                                + " Les fonds retenus vous ont été rendus.");
    }

    @Test
    void unRefusPourCompteDestinationClotureAdapteLeTexte() {
        service.recordBankingEvent(
                rejection("DESTINATION_ACCOUNT_CLOSED", null, UUID.randomUUID()));

        var notification = savedNotifications().getFirst();
        assertThat(notification.getSubject()).isEqualTo("Virement de 6000,00 EUR refusé");
        assertThat(notification.getContent())
                .isEqualTo(
                        "Votre virement de 6000,00 EUR a été refusé car le compte du bénéficiaire"
                                + " est clôturé. Les fonds retenus vous ont été rendus.");
    }

    @Test
    void unRefusPourClientSuspenduAdapteLeTexte() {
        service.recordBankingEvent(rejection("CUSTOMER_SUSPENDED", null, UUID.randomUUID()));

        var notification = savedNotifications().getFirst();
        assertThat(notification.getSubject()).isEqualTo("Virement de 6000,00 EUR refusé");
        assertThat(notification.getContent())
                .isEqualTo(
                        "Votre virement de 6000,00 EUR a été refusé car votre compte est suspendu."
                                + " Les fonds retenus vous ont été rendus.");
    }

    @Test
    void unVirementValideNotifieLEmetteurQuIlAEteEnvoye() {
        var source = UUID.randomUUID();
        var destination = UUID.randomUUID();

        service.recordBankingEvent(transferValidated("CLIENT", source, destination));

        var saved = savedNotifications();
        assertThat(saved).hasSize(2);
        var validated = saved.get(0);
        assertThat(validated.getType()).isEqualTo(NotificationType.TRANSFER_VALIDATED);
        assertThat(validated.getCustomerId()).isEqualTo(source);
        assertThat(validated.getSubject()).isEqualTo("Virement de 20,50 EUR validé et envoyé");
        assertThat(validated.getContent())
                .isEqualTo(
                        "Votre virement de 20,50 EUR a été validé par votre conseiller et envoyé.");
        assertThat(saved.get(1).getType()).isEqualTo(NotificationType.TRANSFER_RECEIVED);
    }

    @Test
    void unEvenementDejaTraiteNeCreeRien() {
        when(processedEvents.markProcessed(any(), any())).thenReturn(false);

        service.recordBankingEvent(operation("DepositCompleted", "CLIENT", UUID.randomUUID()));

        verify(repository, never()).saveAll(any());
        verify(publisher, never()).publishEvent(any(Object.class));
    }

    @SuppressWarnings("unchecked")
    private List<Notification> savedNotifications() {
        ArgumentCaptor<Iterable<Notification>> captor = ArgumentCaptor.forClass(Iterable.class);
        verify(repository).saveAll(captor.capture());
        return (List<Notification>) captor.getValue();
    }

    private static BankingEvent operation(String type, String role, UUID customer) {
        return new BankingEvent(
                UUID.randomUUID(),
                type,
                UUID.randomUUID(),
                "150.00",
                "EUR",
                "650.00",
                role,
                customer,
                null);
    }

    private static BankingEvent transfer(String role, UUID source, UUID destination) {
        return new BankingEvent(
                UUID.randomUUID(),
                "TransferCompleted",
                UUID.randomUUID(),
                "20.50",
                "EUR",
                null,
                role,
                source,
                destination);
    }

    private static BankingEvent transferValidated(String role, UUID source, UUID destination) {
        return new BankingEvent(
                UUID.randomUUID(),
                "TransferCompleted",
                UUID.randomUUID(),
                "20.50",
                "EUR",
                null,
                role,
                source,
                destination,
                true,
                null,
                null);
    }

    private static BankingEvent review(String role, UUID source) {
        return new BankingEvent(
                UUID.randomUUID(),
                "TransferReviewRequested",
                UUID.randomUUID(),
                "6000.00",
                "EUR",
                null,
                role,
                source,
                null,
                false,
                null,
                null);
    }

    private static BankingEvent rejection(String reasonCode, String reason, UUID source) {
        return new BankingEvent(
                UUID.randomUUID(),
                "TransferRejected",
                UUID.randomUUID(),
                "6000.00",
                "EUR",
                null,
                "CLIENT",
                source,
                null,
                false,
                reasonCode,
                reason);
    }
}
