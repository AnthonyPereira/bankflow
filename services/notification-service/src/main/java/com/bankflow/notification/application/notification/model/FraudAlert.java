package com.bankflow.notification.application.notification.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Alerte de fraude reçue du topic {@code bank.fraud-alerts} : {@code ruleCode} désigne la règle qui
 * a déclenché l'alerte, {@code description} son résumé destiné à l'administrateur, {@code demo}
 * vaut {@code true} pour un client de démonstration (absent du message = {@code false}) et {@code
 * occurredAt} la date du fait détecté.
 */
public record FraudAlert(
        UUID eventId,
        UUID customerId,
        String ruleCode,
        String description,
        boolean demo,
        Instant occurredAt) {}
