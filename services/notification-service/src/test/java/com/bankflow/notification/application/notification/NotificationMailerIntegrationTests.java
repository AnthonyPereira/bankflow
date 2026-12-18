package com.bankflow.notification.application.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import com.bankflow.notification.domain.notification.AdminInbox;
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

    @Test
    void laBoiteAdminCommuneEstEnvoyeeASonAdresseDediee() {
        var subject = "Alerte admin " + UUID.randomUUID();
        var id = insererNotificationPendante(AdminInbox.ALL, subject);

        awaitTrue(() -> mailSubjectsFor("admin@bankflow.local").contains(subject));

        assertThat(status(id)).isEqualTo("SENT");
    }

    @Test
    void laBoiteAdminDeDemoEstEnvoyeeASonAdresseDediee() {
        var subject = "Alerte demo " + UUID.randomUUID();
        var id = insererNotificationPendante(AdminInbox.DEMO, subject);

        awaitTrue(() -> mailSubjectsFor("demo.admin@bankflow.local").contains(subject));

        assertThat(status(id)).isEqualTo("SENT");
    }

    /** Insère une notification en attente d'envoi avec un sujet choisi. */
    private UUID insererNotificationPendante(UUID customerId, String subject) {
        var id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO notifications (id, customer_id, event_id, type, subject, content,
                    status, attempts, next_attempt_at, created_at)
                VALUES (?, ?, ?, 'DEPOSIT_COMPLETED', ?, 'Contenu', 'PENDING', 0, ?, ?)
                """,
                id,
                customerId,
                UUID.randomUUID(),
                subject,
                Timestamp.from(Instant.now()),
                Timestamp.from(Instant.now()));
        return id;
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
