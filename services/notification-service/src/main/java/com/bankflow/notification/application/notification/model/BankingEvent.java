package com.bankflow.notification.application.notification.model;

import java.util.UUID;

/**
 * Fait bancaire reçu. Pour un virement, {@code customerId} est l'émetteur et {@code
 * destinationCustomerId} le bénéficiaire ; {@code balanceAfter} est nul pour un virement.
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
        UUID destinationCustomerId) {}
