package com.bankflow.analytics.application.global.exception;

/** Fenêtre de la vue d'ensemble hors bornes (BF-014-08) : le paramètre {@code days} est refusé. */
public class InvalidGlobalWindowException extends RuntimeException {

    public InvalidGlobalWindowException(String message) {
        super(message);
    }
}
