package com.bankflow.notification.api.notification.dto;

import com.bankflow.notification.domain.notification.Notification;
import java.time.Instant;
import java.util.UUID;

/** Notification telle que l'API et le flux SSE la présentent au client. */
public record NotificationResponse(
        UUID id, String type, String subject, String content, Instant createdAt, boolean read) {

    public static NotificationResponse from(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getType().name(),
                notification.getSubject(),
                notification.getContent(),
                notification.getCreatedAt(),
                notification.getReadAt() != null);
    }
}
