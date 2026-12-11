package com.bankflow.notification.application.notification.event;

import java.util.UUID;

/** Publié (événement Spring) après l'enregistrement d'une notification. */
public record NotificationCreated(UUID notificationId, UUID customerId) {}
