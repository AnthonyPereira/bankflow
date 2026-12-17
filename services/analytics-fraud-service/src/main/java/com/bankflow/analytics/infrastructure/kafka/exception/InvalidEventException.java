package com.bankflow.analytics.infrastructure.kafka.exception;

/** Événement illisible ou hors contrat : il part aussitôt en Dead Letter Topic. */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}
