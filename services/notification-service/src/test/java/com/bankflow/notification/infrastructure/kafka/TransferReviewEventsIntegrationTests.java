package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Revues de virements ({@code bank.transfer-reviews}, {@code bank.transfer-outcomes}) et virements
 * validés ({@code bank.transfers}) transformés en notifications (ADR-008).
 */
class TransferReviewEventsIntegrationTests extends NotificationTestSupport {

    @Test
    void uneDemandeDeRevueNotifieLEmetteurEnAttenteDeValidation() throws Exception {
        var source = UUID.randomUUID();
        send(
                "bank.transfer-reviews",
                UUID.randomUUID().toString(),
                reviewMessage(UUID.randomUUID(), source));

        awaitTrue(() -> notificationStatus(source, "TRANSFER_PENDING_REVIEW") != null);
        assertThat(notificationSubject(source, "TRANSFER_PENDING_REVIEW"))
                .isEqualTo("Virement de 6 000,00 EUR en attente de validation");
    }

    @Test
    void unRefusDuConseillerCiteLeMotif() throws Exception {
        var source = UUID.randomUUID();
        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(
                        UUID.randomUUID(),
                        source,
                        "REVIEW_REJECTED",
                        "Origine des fonds inconnue"));

        awaitTrue(() -> notificationStatus(source, "TRANSFER_REJECTED") != null);
        assertThat(notificationSubject(source, "TRANSFER_REJECTED"))
                .isEqualTo("Virement de 6 000,00 EUR refusé : Origine des fonds inconnue");
    }

    @Test
    void unRefusSansMotifNEciteAucunMotif() throws Exception {
        var source = UUID.randomUUID();
        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(UUID.randomUUID(), source, "REVIEW_REJECTED", null));

        awaitTrue(() -> notificationStatus(source, "TRANSFER_REJECTED") != null);
        assertThat(notificationSubject(source, "TRANSFER_REJECTED"))
                .isEqualTo("Virement de 6 000,00 EUR refusé");
    }

    @Test
    void unRefusPourCompteDestinationClotureAdapteLeTexte() throws Exception {
        var source = UUID.randomUUID();
        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(UUID.randomUUID(), source, "DESTINATION_ACCOUNT_CLOSED", null));

        awaitTrue(() -> notificationStatus(source, "TRANSFER_REJECTED") != null);
        assertThat(notificationSubject(source, "TRANSFER_REJECTED"))
                .isEqualTo("Virement de 6 000,00 EUR refusé : compte du bénéficiaire clôturé");
    }

    @Test
    void unRefusPourClientSuspenduAdapteLeTexte() throws Exception {
        var source = UUID.randomUUID();
        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(UUID.randomUUID(), source, "CUSTOMER_SUSPENDED", null));

        awaitTrue(() -> notificationStatus(source, "TRANSFER_REJECTED") != null);
        assertThat(notificationSubject(source, "TRANSFER_REJECTED"))
                .isEqualTo("Virement de 6 000,00 EUR refusé : compte suspendu");
    }

    @Test
    void leMemeRefusPublieDeuxFoisNeCreeQuUneNotification() throws Exception {
        var source = UUID.randomUUID();
        var message = rejectedMessage(UUID.randomUUID(), source, "REVIEW_REJECTED", "Trop risqué");
        send("bank.transfer-outcomes", UUID.randomUUID().toString(), message);
        send("bank.transfer-outcomes", UUID.randomUUID().toString(), message);
        awaitTrue(() -> notificationStatus(source, "TRANSFER_REJECTED") != null);

        // Marqueur : traité après les deux envois précédents
        var markerCustomer = UUID.randomUUID();
        send(
                "bank.transfer-outcomes",
                UUID.randomUUID().toString(),
                rejectedMessage(
                        UUID.randomUUID(), markerCustomer, "REVIEW_REJECTED", "Trop risqué"));
        awaitTrue(() -> notificationStatus(markerCustomer, "TRANSFER_REJECTED") != null);

        assertThat(countNotifications(source)).isEqualTo(1);
    }

    @Test
    void unVirementValideNotifieLEmetteurQuIlAEteEnvoye() throws Exception {
        var source = UUID.randomUUID();
        var destination = UUID.randomUUID();
        send(
                "bank.transfers",
                UUID.randomUUID().toString(),
                validatedTransferMessage(UUID.randomUUID(), source, destination));

        awaitTrue(() -> notificationStatus(source, "TRANSFER_VALIDATED") != null);
        assertThat(notificationSubject(source, "TRANSFER_VALIDATED"))
                .isEqualTo("Virement de 6 000,00 EUR validé et envoyé");
        awaitTrue(() -> notificationStatus(destination, "TRANSFER_RECEIVED") != null);
    }

    private String reviewMessage(UUID eventId, UUID sourceCustomerId) {
        return """
        {"eventId":"%s","eventType":"TransferReviewRequested","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"6000.00",\
        "currency":"EUR","performedByRole":"CLIENT","demo":false}}\
        """
                .formatted(
                        eventId,
                        T1,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        sourceCustomerId,
                        UUID.randomUUID(),
                        UUID.randomUUID());
    }

    private String rejectedMessage(
            UUID eventId, UUID sourceCustomerId, String reasonCode, String reason) {
        var reasonJson = reason == null ? "null" : "\"" + reason + "\"";
        return """
        {"eventId":"%s","eventType":"TransferRejected","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"6000.00",\
        "currency":"EUR","performedByRole":"CLIENT","reasonCode":"%s","reason":%s}}\
        """
                .formatted(
                        eventId,
                        T1,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        sourceCustomerId,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        reasonCode,
                        reasonJson);
    }

    private String validatedTransferMessage(
            UUID eventId, UUID sourceCustomerId, UUID destinationId) {
        return """
        {"eventId":"%s","eventType":"TransferCompleted","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"6000.00",\
        "currency":"EUR","performedByRole":"CLIENT","reviewed":true}}\
        """
                .formatted(
                        eventId,
                        T1,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        sourceCustomerId,
                        UUID.randomUUID(),
                        destinationId);
    }
}
