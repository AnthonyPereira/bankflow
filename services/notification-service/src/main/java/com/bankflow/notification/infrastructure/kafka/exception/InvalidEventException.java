package com.bankflow.notification.infrastructure.kafka.exception;

/** Message Kafka invalide : il ne se corrige pas en réessayant, il part en Dead Letter Topic. */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}
