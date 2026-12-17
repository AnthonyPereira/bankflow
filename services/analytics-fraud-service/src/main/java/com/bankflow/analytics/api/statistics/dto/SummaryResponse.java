package com.bankflow.analytics.api.statistics.dto;

import java.time.LocalDate;
import java.util.List;

/** Revenus et dépenses du client, regroupés par devise. */
public record SummaryResponse(LocalDate from, LocalDate to, List<CurrencySummary> currencies) {

    public record CurrencySummary(
            String currency, String income, String expenses, long operationCount) {}
}
