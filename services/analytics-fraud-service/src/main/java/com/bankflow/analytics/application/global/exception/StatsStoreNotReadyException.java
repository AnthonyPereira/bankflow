package com.bankflow.analytics.application.global.exception;

/** Le magasin des statistiques du jour n'est pas encore disponible (application Streams). */
public class StatsStoreNotReadyException extends RuntimeException {

    public StatsStoreNotReadyException() {
        super("Les statistiques du jour ne sont pas encore disponibles.");
    }
}
