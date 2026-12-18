package com.bankflow.notification.application.notification.model;

import java.util.UUID;

/**
 * Alerte de fraude reçue du topic {@code bank.fraud-alerts} : {@code ruleCode} désigne la règle qui
 * a déclenché l'alerte et {@code description} son résumé destiné à l'administrateur.
 */
public record FraudAlert(UUID eventId, UUID customerId, String ruleCode, String description) {}
