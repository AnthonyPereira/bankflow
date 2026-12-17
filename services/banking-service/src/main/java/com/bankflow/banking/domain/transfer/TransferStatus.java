package com.bankflow.banking.domain.transfer;

/**
 * Statuts de la contrainte de la table {@code transfers}. {@code PENDING} et {@code REJECTED} sont
 * réservés à un traitement asynchrone futur ; {@code PENDING_REVIEW} attend la décision d'un
 * conseiller (ADR-008).
 */
public enum TransferStatus {
    PENDING,
    PENDING_REVIEW,
    COMPLETED,
    REJECTED
}
