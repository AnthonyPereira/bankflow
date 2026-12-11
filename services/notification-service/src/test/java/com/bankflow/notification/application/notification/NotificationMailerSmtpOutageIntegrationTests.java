package com.bankflow.notification.application.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.bankflow.notification.NotificationTestSupport;
import jakarta.mail.internet.MimeMessage;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** SMTP coupé : la notification reste en attente, puis part quand le serveur revient. */
class NotificationMailerSmtpOutageIntegrationTests extends NotificationTestSupport {

    @MockitoSpyBean private JavaMailSender mailSender;

    @Test
    void uneNotificationResteEnAttentePendantLaPanneSmtpPuisPartAuRetour() throws Exception {
        doThrow(new MailSendException("SMTP coupé"))
                .doCallRealMethod()
                .when(mailSender)
                .send(any(MimeMessage.class));

        var customerId = UUID.randomUUID();
        insertContact(customerId, UUID.randomUUID());
        var id = insertNotification(customerId, "Panne " + customerId);

        awaitTrue(() -> attempts(id) == 1);

        assertThat(status(id)).isEqualTo("PENDING");

        // Retour du SMTP : la notification peut repartir tout de suite
        jdbc.update("UPDATE notifications SET next_attempt_at = now() WHERE id = ?", id);

        awaitTrue(() -> "SENT".equals(status(id)));
        awaitTrue(() ->
                mailSubjectsFor("client-" + customerId + "@bankflow.test")
                        .contains("Panne " + customerId));
    }

    private UUID insertNotification(UUID customerId, String subject) {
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

    private String status(UUID id) {
        return jdbc.queryForObject(
                "SELECT status FROM notifications WHERE id = ?", String.class, id);
    }

    private int attempts(UUID id) {
        return jdbc.queryForObject(
                "SELECT attempts FROM notifications WHERE id = ?", Integer.class, id);
    }
}
