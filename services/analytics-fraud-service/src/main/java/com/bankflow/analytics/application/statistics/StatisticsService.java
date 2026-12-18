package com.bankflow.analytics.application.statistics;

import com.bankflow.analytics.application.event.ProcessedEventRecorder;
import com.bankflow.analytics.application.statistics.model.StatisticsEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Agrège les faits bancaires dans {@code daily_statistics}, une seule fois par événement. Le client
 * n'a pas besoin d'être déjà connu : l'agrégation se fait sur le customerId de l'événement, la
 * correspondance avec l'utilisateur n'arrive qu'au moment de la lecture.
 */
@Service
public class StatisticsService {

    static final String CONSUMER_NAME = "analytics-fraud-service";

    private static final String UPSERT =
            """
            INSERT INTO daily_statistics
                (customer_id, account_id, currency, day, type, internal, total, operation_count)
            VALUES (?, ?, ?, ?, ?, ?, ?, 1)
            ON CONFLICT (customer_id, account_id, currency, day, type, internal) DO UPDATE SET
                total = daily_statistics.total + EXCLUDED.total,
                operation_count = daily_statistics.operation_count + 1
            """;

    /**
     * Déduction d'une opération annulée : elle retire son montant et une opération du jour
     * d'origine, sans jamais passer sous zéro. Elle ne crée pas de ligne : si aucune agrégat
     * n'existe (par exemple le jour a été purgé), il n'y a rien à déduire.
     */
    private static final String DEDUCT =
            """
            UPDATE daily_statistics SET
                total = GREATEST(total - ?, 0),
                operation_count = GREATEST(operation_count - 1, 0)
            WHERE customer_id = ? AND account_id = ? AND currency = ? AND day = ?
                AND type = ? AND internal = ?
            """;

    private final ProcessedEventRecorder processedEvents;
    private final JdbcTemplate jdbc;

    StatisticsService(ProcessedEventRecorder processedEvents, JdbcTemplate jdbc) {
        this.processedEvents = processedEvents;
        this.jdbc = jdbc;
    }

    /** Agrège les lignes d'un événement bancaire ; un événement déjà vu est ignoré. */
    @Transactional
    public void recordEvent(StatisticsEvent event) {
        if (!processedEvents.markProcessed(event.eventId(), CONSUMER_NAME)) {
            return;
        }
        for (var row : event.rows()) {
            if (row.deduction()) {
                jdbc.update(
                        DEDUCT,
                        row.amount(),
                        row.customerId(),
                        row.accountId(),
                        row.currency(),
                        java.sql.Date.valueOf(row.day()),
                        row.type(),
                        row.internal());
            } else {
                jdbc.update(
                        UPSERT,
                        row.customerId(),
                        row.accountId(),
                        row.currency(),
                        java.sql.Date.valueOf(row.day()),
                        row.type(),
                        row.internal(),
                        row.amount());
            }
        }
    }
}
