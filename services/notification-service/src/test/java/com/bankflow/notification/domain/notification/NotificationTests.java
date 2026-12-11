package com.bankflow.notification.domain.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationTests {

    @Test
    void uneNouvelleNotificationEstEnAttenteSansEssaiNiLecture() {
        var now = Instant.now();

        var notification =
                Notification.createPending(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        NotificationType.DEPOSIT_COMPLETED,
                        "Dépôt",
                        "Contenu",
                        now);

        assertThat(notification.getId()).isNotNull();
        assertThat(notification.getStatus()).isEqualTo(NotificationStatus.PENDING);
        assertThat(notification.getAttempts()).isZero();
        assertThat(notification.getNextAttemptAt()).isEqualTo(now);
        assertThat(notification.getCreatedAt()).isEqualTo(now);
        assertThat(notification.getReadAt()).isNull();
        assertThat(notification.getSentAt()).isNull();
        assertThat(notification.getSubject()).isEqualTo("Dépôt");
        assertThat(notification.getContent()).isEqualTo("Contenu");
    }

    @Test
    void marquerLueEnregistreLaDateDeLecture() {
        var notification = creerNotification();
        var lecture = Instant.now();

        notification.markRead(lecture);

        assertThat(notification.getReadAt()).isEqualTo(lecture);
    }

    @Test
    void marquerLueDeuxFoisGardeLaPremiereDate() {
        var notification = creerNotification();
        var premiere = Instant.now();
        notification.markRead(premiere);

        notification.markRead(Instant.now());

        assertThat(notification.getReadAt()).isEqualTo(premiere);
    }

    private Notification creerNotification() {
        return Notification.createPending(
                UUID.randomUUID(),
                UUID.randomUUID(),
                NotificationType.DEPOSIT_COMPLETED,
                "Dépôt",
                "Contenu",
                Instant.now());
    }
}
