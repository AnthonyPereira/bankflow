package com.bankflow.analytics.infrastructure.kafka.model;

/**
 * Opération agrégée pour les statistiques du jour (BF-022-04) : aucune donnée client, le montant
 * reste un texte exact jamais converti en double.
 */
public record DailyOperation(
        String eventId,
        String day,
        String kind,
        String currency,
        String amount,
        long occurredAtMillis) {}
