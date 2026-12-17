package com.bankflow.analytics.api.statistics.dto;

import java.time.LocalDate;
import java.util.List;

/** Totaux par type d'opération, regroupés par devise. */
public record TrendsResponse(LocalDate from, LocalDate to, List<CurrencyTrends> currencies) {

    public record CurrencyTrends(String currency, List<TypePoint> byType) {}

    public record TypePoint(String type, String total, long operationCount) {}
}
