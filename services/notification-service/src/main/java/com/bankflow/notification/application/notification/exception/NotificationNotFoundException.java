package com.bankflow.notification.application.notification.exception;

/** La notification n'existe pas ou appartient à un autre client. */
public class NotificationNotFoundException extends RuntimeException {

    public NotificationNotFoundException() {
        super("Notification introuvable.");
    }
}
