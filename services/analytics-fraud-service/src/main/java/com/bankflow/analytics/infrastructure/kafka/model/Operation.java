package com.bankflow.analytics.infrastructure.kafka.model;

/** Opération d'un client issue d'un événement bancaire ; le montant est gardé en texte exact. */
public record Operation(
        String eventId,
        String customerId,
        String kind,
        String amount,
        String currency,
        long occurredAtMillis) {}
