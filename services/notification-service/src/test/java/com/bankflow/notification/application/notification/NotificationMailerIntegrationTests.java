package com.bankflow.notification.application.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationMailerIntegrationTests extends NotificationTestSupport {

    @Test
    void unClientSansContactResteEnAttenteAvecUnEssai() {
        var id = insertNotification(UUID.randomUUID(), 0);

        awaitTrue(() -> attempts(id) == 1);

        assertThat(status(id)).isEqualTo("PENDING");
    }

    @Test
    void auDernierEssaiSansContactLaNotificationPasseEnEchec() {
        var id = insertNotification(UUID.randomUUID(), 7);

        awaitTrue(() -> "FAILED".equals(status(id)));

        assertThat(attempts(id)).isEqualTo(8);
    }

    private UUID insertNotification(UUID customerId, int attempts) {
        var id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO notifications (id, customer_id, event_id, type, subject, content,
                    status, attempts, next_attempt_at, created_at)
                VALUES (?, ?, ?, 'DEPOSIT_COMPLETED', 'Sujet', 'Contenu', 'PENDING', ?, ?, ?)
                """,
                id,
                customerId,
                UUID.randomUUID(),
                attempts,
                Timestamp.from(Instant.now()),
                Timestamp.from(Instant.now()));
        return id;
    }

    private String status(UUID id) {
        return jdbc.queryForObject(
                "SELECT status FROM notifications WHERE id = ?", String.class, id);
    }

    private int attempts(UUID id) {
        return jdbc.queryForObject(
                "SELECT attempts FROM notifications WHERE id = ?", Integer.class, id);
    }
}
