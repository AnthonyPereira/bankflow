package com.bankflow.banking.domain.welcome;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * État local d'une saga de bienvenue (ADR-008, section 2.6) : le compte ouvert pour le client et,
 * une fois accordé, la transaction du bonus. Une seule saga par client.
 */
@Entity
@Table(name = "welcome_accounts")
public class WelcomeAccount {

    @Id
    @Column(name = "saga_id", nullable = false, updatable = false)
    private UUID sagaId;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "account_id")
    private UUID accountId;

    @Column(name = "bonus_transaction_id")
    private UUID bonusTransactionId;

    @Column(name = "cancelled", nullable = false)
    private boolean cancelled = false;

    protected WelcomeAccount() {}

    public WelcomeAccount(UUID sagaId, UUID customerId, UUID accountId) {
        this.sagaId = sagaId;
        this.customerId = customerId;
        this.accountId = accountId;
    }

    /** Le bonus est accordé : la transaction de dépôt est mémorisée pour l'annulation. */
    public void markGranted(UUID bonusTransactionId) {
        this.bonusTransactionId = bonusTransactionId;
    }

    public void markCancelled() {
        this.cancelled = true;
    }

    public UUID getSagaId() {
        return sagaId;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public UUID getBonusTransactionId() {
        return bonusTransactionId;
    }

    public boolean isCancelled() {
        return cancelled;
    }
}
