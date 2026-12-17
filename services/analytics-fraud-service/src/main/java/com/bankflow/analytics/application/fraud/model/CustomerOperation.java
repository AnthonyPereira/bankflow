package com.bankflow.analytics.application.fraud.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Une opération d'un client vue dans un événement bancaire déjà consommé : dépôt, retrait ou
 * virement émis. {@code eventId} est l'identifiant unique de l'événement source.
 */
public record CustomerOperation(
        UUID eventId,
        UUID customerId,
        String kind,
        BigDecimal amount,
        String currency,
        Instant occurredAt) {}
