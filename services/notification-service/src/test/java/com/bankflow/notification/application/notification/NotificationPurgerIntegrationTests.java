package com.bankflow.notification.application.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** La purge ne supprime que les notifications créées depuis plus de 180 jours. */
class NotificationPurgerIntegrationTests extends NotificationTestSupport {

    @Autowired private NotificationPurger purger;

    @Test
    void laPurgeSupprimeLesNotificationsExpiresEtGardeLesAutres() {
        var old =
                insertNotification(
                        UUID.randomUUID(), Instant.now().minus(181, ChronoUnit.DAYS), true);
        var recent =
                insertNotification(
                        UUID.randomUUID(), Instant.now().minus(1, ChronoUnit.DAYS), false);

        int deleted = purger.purgeExpired();

        // Seules les lignes du test comptent : d'autres classes peuvent en insérer
        assertThat(deleted).isGreaterThanOrEqualTo(1);
        List<UUID> remaining =
                jdbc.queryForList(
                        "SELECT id FROM notifications WHERE id IN (?, ?)", UUID.class, old, recent);
        assertThat(remaining).containsExactly(recent).doesNotContain(old);
    }
}
