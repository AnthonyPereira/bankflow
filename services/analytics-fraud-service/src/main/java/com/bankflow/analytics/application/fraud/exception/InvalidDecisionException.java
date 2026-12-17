package com.bankflow.analytics.application.fraud.exception;

/** Décision invalide : type inconnu ou motif manquant pour un refus (400). */
public class InvalidDecisionException extends RuntimeException {

    public InvalidDecisionException(String message) {
        super(message);
    }
}
