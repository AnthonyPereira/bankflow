package com.bankflow.notification.domain.notification;

/** État de l'envoi de l'email : en attente (ou en reprise), envoyé, abandonné. */
public enum NotificationStatus {
    PENDING,
    SENT,
    FAILED
}
