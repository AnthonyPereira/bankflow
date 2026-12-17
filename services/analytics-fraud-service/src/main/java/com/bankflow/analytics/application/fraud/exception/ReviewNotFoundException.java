package com.bankflow.analytics.application.fraud.exception;

/** Revue introuvable, ou invisible pour un administrateur restreint à la démonstration. */
public class ReviewNotFoundException extends RuntimeException {

    public ReviewNotFoundException() {
        super("Revue introuvable.");
    }
}
