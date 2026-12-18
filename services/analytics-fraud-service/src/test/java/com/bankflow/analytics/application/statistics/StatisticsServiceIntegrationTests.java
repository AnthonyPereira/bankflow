package com.bankflow.analytics.application.statistics;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsTestSupport;
import com.bankflow.analytics.api.statistics.dto.SummaryResponse;
import com.bankflow.analytics.application.statistics.model.StatisticsEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Agrégation dans {@code daily_statistics} puis lecture des revenus, dépenses et nombre
 * d'opérations : dépôt, retrait, virement vers un autre client et virement entre les comptes du
 * même client. Le service est en SQL pur : la base est réelle (Testcontainers).
 */
class StatisticsServiceIntegrationTests extends AnalyticsTestSupport {

    private static final LocalDate DAY = LocalDate.parse("2026-12-01");
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-17T12:00:00Z"), ZoneOffset.UTC);
    private static final StatisticsRange RANGE =
            StatisticsRange.of("2026-11-01", "2026-12-31", CLOCK);

    @Autowired private StatisticsService statisticsService;
    @Autowired private StatisticsQueryService statisticsQueryService;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void unDepotCompteCommeUnRevenu() {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        knownCustomer(customerId, userId);
        record(
                new StatisticsEvent.StatisticRow(
                        customerId,
                        accountId,
                        "EUR",
                        DAY,
                        "DEPOSIT",
                        false,
                        new BigDecimal("150.00"),
                        false));

        var summary = statisticsQueryService.summary(userId, RANGE, null);

        var currency = single(summary);
        assertThat(currency.currency()).isEqualTo("EUR");
        assertThat(currency.income()).isEqualTo("150.00");
        assertThat(currency.expenses()).isEqualTo("0.00");
        assertThat(currency.operationCount()).isEqualTo(1);
    }

    @Test
    void unRetraitCompteCommeUneDepense() {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        knownCustomer(customerId, userId);
        record(
                new StatisticsEvent.StatisticRow(
                        customerId,
                        accountId,
                        "EUR",
                        DAY,
                        "WITHDRAWAL",
                        false,
                        new BigDecimal("30.00"),
                        false));

        var summary = statisticsQueryService.summary(userId, RANGE, null);

        var currency = single(summary);
        assertThat(currency.income()).isEqualTo("0.00");
        assertThat(currency.expenses()).isEqualTo("30.00");
        assertThat(currency.operationCount()).isEqualTo(1);
    }

    @Test
    void unVirementEntreDeuxClientsComptePourLEmetteurEtLeBeneficiaire() {
        var emitter = UUID.randomUUID();
        var emitterUser = UUID.randomUUID();
        var beneficiary = UUID.randomUUID();
        var beneficiaryUser = UUID.randomUUID();
        var sourceAccount = UUID.randomUUID();
        var destinationAccount = UUID.randomUUID();
        knownCustomer(emitter, emitterUser);
        knownCustomer(beneficiary, beneficiaryUser);
        record(
                new StatisticsEvent.StatisticRow(
                        emitter,
                        sourceAccount,
                        "EUR",
                        DAY,
                        "TRANSFER_OUT",
                        false,
                        new BigDecimal("20.50"),
                        false));
        record(
                new StatisticsEvent.StatisticRow(
                        beneficiary,
                        destinationAccount,
                        "EUR",
                        DAY,
                        "TRANSFER_IN",
                        false,
                        new BigDecimal("20.50"),
                        false));

        var emitterSummary = statisticsQueryService.summary(emitterUser, RANGE, sourceAccount);
        var currency = single(emitterSummary);
        assertThat(currency.expenses()).isEqualTo("20.50");
        assertThat(currency.income()).isEqualTo("0.00");
        assertThat(currency.operationCount()).isEqualTo(1);

        var beneficiarySummary =
                statisticsQueryService.summary(beneficiaryUser, RANGE, destinationAccount);
        currency = single(beneficiarySummary);
        assertThat(currency.income()).isEqualTo("20.50");
        assertThat(currency.expenses()).isEqualTo("0.00");
        assertThat(currency.operationCount()).isEqualTo(1);
    }

    @Test
    void unVirementEntreSesPropresComptesEstInterneEtExcluSansAccountId() {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var sourceAccount = UUID.randomUUID();
        var destinationAccount = UUID.randomUUID();
        knownCustomer(customerId, userId);
        record(
                new StatisticsEvent.StatisticRow(
                        customerId,
                        sourceAccount,
                        "EUR",
                        DAY,
                        "TRANSFER_OUT",
                        true,
                        new BigDecimal("20.50"),
                        false));
        record(
                new StatisticsEvent.StatisticRow(
                        customerId,
                        destinationAccount,
                        "EUR",
                        DAY,
                        "TRANSFER_IN",
                        true,
                        new BigDecimal("20.50"),
                        false));

        // Sans compte précis, les virements internes sont exclus des revenus et dépenses
        assertThat(statisticsQueryService.summary(userId, RANGE, null).currencies()).isEmpty();

        var sourceSummary = statisticsQueryService.summary(userId, RANGE, sourceAccount);
        var currency = single(sourceSummary);
        assertThat(currency.expenses()).isEqualTo("20.50");
        assertThat(currency.income()).isEqualTo("0.00");
        assertThat(currency.operationCount()).isEqualTo(1);

        var destinationSummary = statisticsQueryService.summary(userId, RANGE, destinationAccount);
        currency = single(destinationSummary);
        assertThat(currency.income()).isEqualTo("20.50");
        assertThat(currency.expenses()).isEqualTo("0.00");
        assertThat(currency.operationCount()).isEqualTo(1);
    }

    private void record(StatisticsEvent.StatisticRow row) {
        // markProcessed exige une transaction (propagation MANDATORY)
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status ->
                        statisticsService.recordEvent(
                                new StatisticsEvent(UUID.randomUUID(), T1, List.of(row))));
    }

    private void knownCustomer(UUID customerId, UUID userId) {
        jdbc.update(
                "INSERT INTO customer_contacts (customer_id, user_id, updated_at) VALUES (?, ?, ?)",
                customerId,
                userId,
                java.sql.Timestamp.from(T1));
    }

    private static SummaryResponse.CurrencySummary single(SummaryResponse summary) {
        assertThat(summary.currencies()).hasSize(1);
        return summary.currencies().getFirst();
    }
}
