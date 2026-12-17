package com.bankflow.banking.domain.account.exception;

public class AccountHeldFundsException extends RuntimeException {

    public AccountHeldFundsException() {
        super("Le compte porte une réservation de fonds en attente de revue.");
    }
}
