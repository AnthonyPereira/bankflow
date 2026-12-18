package com.bankflow.banking.application.transfer;

import com.bankflow.banking.domain.money.Money;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Métriques métier des virements (BF-020-03), consommées par les dashboards. Aucun identifiant ni
 * donnée client : la devise et un code métier d'un ensemble fermé suffisent. Le montant, un {@code
 * BigDecimal}, est converti en double uniquement au moment de la mesure.
 */
@Component
public class TransferMetrics {

    /** Codes métier possibles d'un refus à la création : ensemble fermé, tag {@code reason}. */
    static final String[] REJECTION_REASONS = {
        "ACCOUNT_NOT_FOUND",
        "CUSTOMER_SUSPENDED",
        "ACCOUNT_CLOSED",
        "DESTINATION_ACCOUNT_NOT_FOUND",
        "SAME_ACCOUNT",
        "CURRENCY_MISMATCH",
        "INSUFFICIENT_FUNDS"
    };

    private final MeterRegistry meters;

    TransferMetrics(MeterRegistry meters) {
        this.meters = meters;
    }

    /**
     * Distribution des montants des virements exécutés, par devise. Comptée après le commit, comme
     * le compteur d'issues : si la transaction est annulée, le virement n'a pas eu lieu.
     */
    public void recordExecuted(Money money) {
        Runnable record =
                () ->
                        DistributionSummary.builder("bankflow.transfers.amount")
                                .tag("currency", money.currency().name())
                                .register(meters)
                                .record(money.amount().doubleValue());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            record.run();
                        }
                    });
        } else {
            record.run();
        }
    }

    /**
     * Compteur des refus à la création. Mesuré immédiatement : un refus annule la transaction,
     * aucun commit n'a lieu.
     */
    public void recordRejected(String reason) {
        meters.counter("bankflow.transfers.rejected", "reason", reason).increment();
    }
}
