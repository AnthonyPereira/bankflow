package com.bankflow.analytics.application.global;

import com.bankflow.analytics.api.global.dto.GlobalStatsResponse;
import com.bankflow.analytics.api.global.dto.GlobalStatsResponse.DayTotal;
import com.bankflow.analytics.api.global.dto.GlobalStatsResponse.Volume;
import com.bankflow.analytics.application.global.exception.InvalidGlobalWindowException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vue d'ensemble de la banque pour le tableau de bord administrateur (BF-014-08). Un administrateur
 * de démonstration ne voit que les données des clients {@code demo = true}. Un virement n'est
 * compté qu'une seule fois : seul son type {@code TRANSFER_OUT} alimente les virements.
 */
@Service
public class GlobalStatsService {

    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 365;

    private static final String COUNTS =
            """
            SELECT
              (SELECT count(*) FROM customer_contacts WHERE (demo OR NOT ?)),
              (SELECT count(*) FROM fraud_alerts WHERE status = 'OPEN' AND (demo OR NOT ?)),
              (SELECT count(*) FROM transfer_reviews WHERE status = 'OPEN' AND (demo OR NOT ?))
            """;

    private static final String VOLUMES =
            """
            SELECT ds.currency,
                   COALESCE(SUM(ds.total) FILTER (WHERE ds.type = 'DEPOSIT'), 0),
                   COALESCE(SUM(ds.total) FILTER (WHERE ds.type = 'WITHDRAWAL'), 0),
                   COALESCE(SUM(ds.total) FILTER (WHERE ds.type = 'TRANSFER_OUT'), 0),
                   COALESCE(SUM(ds.operation_count)
                            FILTER (WHERE ds.type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT')), 0)
            FROM daily_statistics ds
            LEFT JOIN customer_contacts cc ON cc.customer_id = ds.customer_id
            WHERE ds.day BETWEEN ? AND ? AND (cc.demo OR NOT ?)
            GROUP BY ds.currency
            ORDER BY ds.currency
            """;

    private static final String DAILY =
            """
            SELECT ds.day, ds.currency,
                   COALESCE(SUM(ds.operation_count), 0),
                   COALESCE(SUM(ds.total), 0)
            FROM daily_statistics ds
            LEFT JOIN customer_contacts cc ON cc.customer_id = ds.customer_id
            WHERE ds.day BETWEEN ? AND ?
              AND ds.type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT')
              AND (cc.demo OR NOT ?)
            GROUP BY ds.day, ds.currency
            ORDER BY ds.day, ds.currency
            """;

    private final JdbcTemplate jdbc;
    private final Clock clock;

    GlobalStatsService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Fenêtre bornée à 365 jours : les volumes et totaux journaliers regroupés par devise. */
    @Transactional(readOnly = true)
    public GlobalStatsResponse stats(int days, boolean demoOnly) {
        if (days < MIN_DAYS || days > MAX_DAYS) {
            throw new InvalidGlobalWindowException(
                    "Le paramètre days doit être compris entre 1 et 365");
        }
        var today = LocalDate.now(clock);
        var start = today.minusDays(days - 1L);
        var counts =
                jdbc.queryForObject(
                        COUNTS,
                        (result, row) ->
                                new long[] {
                                    result.getLong(1), result.getLong(2), result.getLong(3)
                                },
                        demoOnly,
                        demoOnly,
                        demoOnly);
        var volumes = new ArrayList<Volume>();
        jdbc.query(
                VOLUMES,
                result -> {
                    volumes.add(
                            new Volume(
                                    result.getString(1),
                                    money(result.getBigDecimal(2)),
                                    money(result.getBigDecimal(3)),
                                    money(result.getBigDecimal(4)),
                                    result.getLong(5)));
                },
                java.sql.Date.valueOf(start),
                java.sql.Date.valueOf(today),
                demoOnly);
        var daily = new ArrayList<DayTotal>();
        jdbc.query(
                DAILY,
                result -> {
                    daily.add(
                            new DayTotal(
                                    result.getDate(1).toLocalDate(),
                                    result.getString(2),
                                    result.getLong(3),
                                    money(result.getBigDecimal(4))));
                },
                java.sql.Date.valueOf(start),
                java.sql.Date.valueOf(today),
                demoOnly);
        return new GlobalStatsResponse(
                counts != null ? counts[0] : 0,
                counts != null ? counts[1] : 0,
                counts != null ? counts[2] : 0,
                volumes,
                daily);
    }

    /** Montant en texte à deux décimales, par exemple « 190.50 ». */
    private static String money(BigDecimal amount) {
        return amount.setScale(2).toPlainString();
    }
}
