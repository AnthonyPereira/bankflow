package com.bankflow.analytics.application.statistics;

import com.bankflow.analytics.api.statistics.dto.ExpensesResponse;
import com.bankflow.analytics.api.statistics.dto.ExpensesResponse.CurrencyDays;
import com.bankflow.analytics.api.statistics.dto.ExpensesResponse.DayPoint;
import com.bankflow.analytics.api.statistics.dto.SummaryResponse;
import com.bankflow.analytics.api.statistics.dto.SummaryResponse.CurrencySummary;
import com.bankflow.analytics.api.statistics.dto.TrendsResponse;
import com.bankflow.analytics.api.statistics.dto.TrendsResponse.TypePoint;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lecture des statistiques du client porteur du JWT. Les montants sont des textes à deux décimales,
 * jamais de somme entre devises : tout est regroupé par devise.
 */
@Service
public class StatisticsQueryService {

    private static final String CUSTOMER_BY_USER =
            "SELECT customer_id FROM customer_contacts WHERE user_id = ?";

    private final JdbcTemplate jdbc;

    StatisticsQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public SummaryResponse summary(UUID userId, StatisticsRange range, UUID accountId) {
        var customerId = customerIdOf(userId);
        if (customerId == null) {
            return new SummaryResponse(range.from(), range.to(), List.of());
        }
        var sql =
                """
                SELECT currency,
                       COALESCE(SUM(total) FILTER (WHERE type IN ('DEPOSIT', 'TRANSFER_IN')), 0),
                       COALESCE(SUM(total) FILTER (WHERE type IN ('WITHDRAWAL', 'TRANSFER_OUT')), 0),
                       COALESCE(SUM(operation_count), 0)
                FROM daily_statistics
                WHERE customer_id = ? AND day BETWEEN ? AND ?%s
                GROUP BY currency
                ORDER BY currency
                """
                        .formatted(accountFilter(accountId));
        var currencies = new ArrayList<CurrencySummary>();
        jdbc.query(
                sql,
                result -> {
                    currencies.add(
                            new CurrencySummary(
                                    result.getString(1),
                                    money(result.getBigDecimal(2)),
                                    money(result.getBigDecimal(3)),
                                    result.getLong(4)));
                },
                params(customerId, range, accountId));
        return new SummaryResponse(range.from(), range.to(), currencies);
    }

    @Transactional(readOnly = true)
    public ExpensesResponse expenses(UUID userId, StatisticsRange range, UUID accountId) {
        var customerId = customerIdOf(userId);
        if (customerId == null) {
            return new ExpensesResponse(range.from(), range.to(), List.of());
        }
        var sql =
                """
                SELECT currency, day,
                       COALESCE(SUM(total) FILTER (WHERE type IN ('DEPOSIT', 'TRANSFER_IN')), 0),
                       COALESCE(SUM(total) FILTER (WHERE type IN ('WITHDRAWAL', 'TRANSFER_OUT')), 0)
                FROM daily_statistics
                WHERE customer_id = ? AND day BETWEEN ? AND ?%s
                GROUP BY currency, day
                ORDER BY currency, day
                """
                        .formatted(accountFilter(accountId));
        var currencies = new ArrayList<CurrencyDays>();
        jdbc.query(
                sql,
                result -> {
                    var currency = result.getString(1);
                    var day =
                            new DayPoint(
                                    result.getDate(2).toLocalDate(),
                                    money(result.getBigDecimal(3)),
                                    money(result.getBigDecimal(4)));
                    if (!currencies.isEmpty() && currencies.getLast().currency().equals(currency)) {
                        currencies.getLast().days().add(day);
                    } else {
                        var days = new ArrayList<DayPoint>();
                        days.add(day);
                        currencies.add(new CurrencyDays(currency, days));
                    }
                },
                params(customerId, range, accountId));
        return new ExpensesResponse(range.from(), range.to(), currencies);
    }

    @Transactional(readOnly = true)
    public TrendsResponse trends(UUID userId, StatisticsRange range, UUID accountId) {
        var customerId = customerIdOf(userId);
        if (customerId == null) {
            return new TrendsResponse(range.from(), range.to(), List.of());
        }
        var sql =
                """
                SELECT currency, type, SUM(total), SUM(operation_count)
                FROM daily_statistics
                WHERE customer_id = ? AND day BETWEEN ? AND ?%s
                GROUP BY currency, type
                ORDER BY currency, type
                """
                        .formatted(accountFilter(accountId));
        var currencies = new ArrayList<TrendsResponse.CurrencyTrends>();
        jdbc.query(
                sql,
                result -> {
                    var currency = result.getString(1);
                    var point =
                            new TypePoint(
                                    result.getString(2),
                                    money(result.getBigDecimal(3)),
                                    result.getLong(4));
                    if (!currencies.isEmpty() && currencies.getLast().currency().equals(currency)) {
                        currencies.getLast().byType().add(point);
                    } else {
                        var byType = new ArrayList<TypePoint>();
                        byType.add(point);
                        currencies.add(new TrendsResponse.CurrencyTrends(currency, byType));
                    }
                },
                params(customerId, range, accountId));
        return new TrendsResponse(range.from(), range.to(), currencies);
    }

    /** Un compte d'un autre client ne produit simplement aucune ligne. */
    private static String accountFilter(UUID accountId) {
        if (accountId == null) {
            // Sans compte précis, les virements entre deux comptes du même client sont exclus
            return " AND internal = FALSE";
        }
        return " AND account_id = ?";
    }

    private static Object[] params(UUID customerId, StatisticsRange range, UUID accountId) {
        if (accountId == null) {
            return new Object[] {
                customerId, java.sql.Date.valueOf(range.from()), java.sql.Date.valueOf(range.to())
            };
        }
        return new Object[] {
            customerId,
            java.sql.Date.valueOf(range.from()),
            java.sql.Date.valueOf(range.to()),
            accountId
        };
    }

    /** Utilisateur sans client connu : statistiques vides, sans erreur. */
    private UUID customerIdOf(UUID userId) {
        var ids = jdbc.queryForList(CUSTOMER_BY_USER, UUID.class, userId);
        return ids.isEmpty() ? null : ids.getFirst();
    }

    /** Montant en texte à deux décimales, par exemple « 190.50 ». */
    private static String money(BigDecimal amount) {
        return amount.setScale(2).toPlainString();
    }
}
