package com.bankflow.banking.application.statement.exception;

public class StatementTooLargeException extends RuntimeException {

    public StatementTooLargeException() {
        super("Le relevé contient trop d'opérations, resserrez la période.");
    }
}
