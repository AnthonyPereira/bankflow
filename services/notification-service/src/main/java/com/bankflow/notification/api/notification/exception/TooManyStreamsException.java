package com.bankflow.notification.api.notification.exception;

/** Le plafond global de flux de notifications ouverts est atteint. */
public class TooManyStreamsException extends RuntimeException {

    public TooManyStreamsException() {
        super("Trop de flux de notifications ouverts.");
    }
}
