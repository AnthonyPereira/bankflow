package com.bankflow.notification.domain.notification;

/** Fait bancaire à l'origine d'une notification. */
public enum NotificationType {
    DEPOSIT_COMPLETED,
    WITHDRAWAL_COMPLETED,
    TRANSFER_SENT,
    TRANSFER_RECEIVED,
    TRANSFER_PENDING_REVIEW,
    TRANSFER_REJECTED,
    TRANSFER_VALIDATED,
    FRAUD_ALERT,
    ADMIN_FRAUD_ALERT
}
