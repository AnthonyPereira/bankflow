package com.bankflow.analytics.application.fraud.exception;

/** La revue a déjà été décidée par un autre administrateur (409). */
public class ReviewAlreadyDecidedException extends RuntimeException {

    public ReviewAlreadyDecidedException() {
        super("La revue a déjà été décidée.");
    }
}
