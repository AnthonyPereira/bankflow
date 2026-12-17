package com.bankflow.banking.application.statement.model;

/**
 * Une ligne de relevé, déjà prête à être rendue : date en Europe/Paris, type en français, libellé
 * de l'opération, montant signé et solde du compte après l'opération.
 */
public record StatementLine(
        String date, String type, String label, String amount, String balanceAfter) {}
