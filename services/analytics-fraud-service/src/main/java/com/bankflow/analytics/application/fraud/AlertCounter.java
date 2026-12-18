package com.bankflow.analytics.application.fraud;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Compte les alertes créées ({@code bankflow.fraud.alerts}) seulement après le commit : une
 * transaction annulée ne compte pas.
 */
@Component
class AlertCounter {

    private final MeterRegistry meters;

    AlertCounter(MeterRegistry meters) {
        this.meters = meters;
    }

    /** À appeler dans la transaction qui crée l'alerte. */
    void countAfterCommit(String ruleCode) {
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        meters.counter("bankflow.fraud.alerts", "rule", ruleCode).increment();
                    }
                });
    }
}
