package com.bankflow.analytics.application.fraud.exception;

/** Alerte de fraude inconnue ou invisible pour l'administrateur qui la demande. */
public class AlertNotFoundException extends RuntimeException {

    public AlertNotFoundException() {
        super("Alerte de fraude inconnue");
    }
}
