package com.bankflow.analytics.api.statistics.dto;

import java.time.LocalDate;
import java.util.List;

/** Revenus et dépenses jour par jour ; les jours sans opération sont omis, tri croissant. */
public record ExpensesResponse(LocalDate from, LocalDate to, List<CurrencyDays> currencies) {

    public record CurrencyDays(String currency, List<DayPoint> days) {}

    public record DayPoint(LocalDate date, String income, String expenses) {}
}
