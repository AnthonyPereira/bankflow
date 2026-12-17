package com.bankflow.analytics.application.statistics;

import com.bankflow.analytics.application.statistics.exception.InvalidStatisticsRangeException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * Fenêtre de lecture des statistiques : paramètres {@code from} et {@code to} optionnels au format
 * ISO, par défaut les 30 derniers jours en zone Europe/Paris, au maximum 366 jours.
 */
public record StatisticsRange(LocalDate from, LocalDate to) {

    static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    static final int MAX_DAYS = 366;

    public static StatisticsRange of(String from, String to, Clock clock) {
        var today = LocalDate.now(clock.withZone(PARIS));
        LocalDate start;
        LocalDate end;
        try {
            end = to == null ? today : LocalDate.parse(to);
            start = from == null ? end.minusDays(29) : LocalDate.parse(from);
        } catch (DateTimeParseException exception) {
            throw new InvalidStatisticsRangeException(
                    "Paramètre from ou to n'est pas une date ISO");
        }
        if (start.isAfter(end)) {
            throw new InvalidStatisticsRangeException("La date from est postérieure à la date to");
        }
        if (ChronoUnit.DAYS.between(start, end) > MAX_DAYS) {
            throw new InvalidStatisticsRangeException("La plage demandée dépasse 366 jours");
        }
        return new StatisticsRange(start, end);
    }
}
