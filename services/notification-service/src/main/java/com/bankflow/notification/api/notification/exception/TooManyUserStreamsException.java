package com.bankflow.notification.api.notification.exception;

/** Le plafond de flux de notifications ouverts pour cet utilisateur est atteint. */
public class TooManyUserStreamsException extends RuntimeException {

    public TooManyUserStreamsException() {
        super("Trop de flux ouverts pour cet utilisateur");
    }
}
