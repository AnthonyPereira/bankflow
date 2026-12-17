package com.bankflow.analytics.application.statistics.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Événement bancaire décodé, prêt à être agrégé dans {@code daily_statistics}. */
public record StatisticsEvent(UUID eventId, Instant occurredAt, List<StatisticRow> rows) {

    /**
     * Une contribution : une ligne d'agrégation avec son montant exact. Une déduction ({@code
     * deduction} vrai) retire le montant du jour de l'opération annulée, sans créer de ligne.
     */
    public record StatisticRow(
            UUID customerId,
            UUID accountId,
            String currency,
            LocalDate day,
            String type,
            boolean internal,
            BigDecimal amount,
            boolean deduction) {}
}
