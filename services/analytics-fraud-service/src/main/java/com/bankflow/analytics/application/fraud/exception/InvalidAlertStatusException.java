package com.bankflow.analytics.application.fraud.exception;

/** Statut d'alerte demandé hors de ceux admis par l'API. */
public class InvalidAlertStatusException extends RuntimeException {

    public InvalidAlertStatusException(String message) {
        super(message);
    }
}
