package com.bankflow.customer.infrastructure.kafka.exception;

/**
 * Événement Kafka inexploitable (illisible, type ou version inconnus, champ invalide). L'erreur est
 * permanente : le message part directement en Dead Letter Topic, sans nouvelle tentative.
 */
public class InvalidEventException extends RuntimeException {

    /**
     * @param reason la raison, sans jamais reprendre le contenu de l'événement
     */
    public InvalidEventException(String reason) {
        super(reason);
    }
}
