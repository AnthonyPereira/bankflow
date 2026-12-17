package com.bankflow.notification.application.notification.model;

import java.util.UUID;

/**
 * Fait bancaire reçu. Pour un virement, {@code customerId} est l'émetteur et {@code
 * destinationCustomerId} le bénéficiaire ; {@code balanceAfter} est nul pour un virement. Pour un
 * refus ({@code TransferRejected}), {@code reasonCode} et {@code reason} portent la décision. Les
 * autres événements laissent ces champs à leurs valeurs neutres.
 */
public record BankingEvent(
        UUID eventId,
        String eventType,
        UUID accountId,
        String amount,
        String currency,
        String balanceAfter,
        String performedByRole,
        UUID customerId,
        UUID destinationCustomerId,
        boolean reviewed,
        String reasonCode,
        String reason) {

    /** Constructeur des événements sans revue ni refus (dépôt, retrait, virement simple). */
    public BankingEvent(
            UUID eventId,
            String eventType,
            UUID accountId,
            String amount,
            String currency,
            String balanceAfter,
            String performedByRole,
            UUID customerId,
            UUID destinationCustomerId) {
        this(
                eventId,
                eventType,
                accountId,
                amount,
                currency,
                balanceAfter,
                performedByRole,
                customerId,
                destinationCustomerId,
                false,
                null,
                null);
    }
}
