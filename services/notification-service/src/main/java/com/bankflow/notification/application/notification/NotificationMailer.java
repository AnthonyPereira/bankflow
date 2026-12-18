package com.bankflow.notification.application.notification;

import com.bankflow.notification.domain.notification.AdminInbox;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.mail.MessagingException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Envoie les emails des notifications en attente, avec reprise espacée en cas d'échec. Les journaux
 * ne citent jamais l'adresse ni le contenu. Chaque email est envoyé et marqué dans sa propre
 * transaction : un échec ne renvoie pas les emails déjà partis. Le passage s'arrête à la première
 * panne SMTP.
 */
@Service
public class NotificationMailer {

    private static final Logger log = LoggerFactory.getLogger(NotificationMailer.class);

    private static final int BATCH_SIZE = 50;
    private static final Duration BASE_DELAY = Duration.ofSeconds(30);
    private static final Duration MAX_DELAY = Duration.ofHours(1);
    private static final int MAX_SHIFT = 20;

    private static final String SELECT_PENDING =
            """
            SELECT n.id, n.subject, n.content, n.attempts, n.customer_id, c.email
            FROM notifications n
            LEFT JOIN customer_contacts c ON c.customer_id = n.customer_id
            WHERE n.status = 'PENDING' AND n.next_attempt_at <= ?
            ORDER BY n.created_at
            LIMIT 1
            FOR UPDATE OF n SKIP LOCKED
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;
    private final Clock clock;
    private final String from;
    private final String adminEmail;
    private final String demoAdminEmail;
    private final int maxAttempts;
    private final MeterRegistry meters;

    NotificationMailer(
            JdbcTemplate jdbc,
            TransactionTemplate transaction,
            JavaMailSender mailSender,
            TemplateEngine templateEngine,
            Clock clock,
            @Value("${bankflow.notifications.from}") String from,
            @Value("${bankflow.notifications.admin-email:admin@bankflow.local}") String adminEmail,
            @Value("${bankflow.notifications.demo-admin-email:demo.admin@bankflow.local}")
                    String demoAdminEmail,
            @Value("${bankflow.notifications.max-attempts}") int maxAttempts,
            MeterRegistry meters) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.clock = clock;
        this.from = from;
        this.adminEmail = adminEmail;
        this.demoAdminEmail = demoAdminEmail;
        this.maxAttempts = maxAttempts;
        this.meters = meters;
    }

    /** Envoie un lot de notifications en attente et renvoie le nombre d'emails envoyés. */
    @Scheduled(fixedDelayString = "${bankflow.notifications.send-delay}")
    public int sendPending() {
        int sent = 0;
        for (int i = 0; i < BATCH_SIZE; i++) {
            var outcome = transaction.execute(status -> sendNext(Instant.now(clock)));
            if (outcome == null || outcome == Outcome.NONE || outcome == Outcome.SMTP_FAILURE) {
                // Plus rien à envoyer, ou serveur SMTP en panne : le prochain passage reprendra
                break;
            }
            if (outcome == Outcome.SENT) {
                sent++;
            }
        }
        return sent;
    }

    private enum Outcome {
        NONE,
        SENT,
        SKIPPED,
        SMTP_FAILURE
    }

    private Outcome sendNext(Instant now) {
        var pending =
                jdbc.query(
                        SELECT_PENDING,
                        (rs, row) ->
                                new PendingNotification(
                                        rs.getObject("id", UUID.class),
                                        rs.getString("subject"),
                                        rs.getString("content"),
                                        rs.getInt("attempts"),
                                        rs.getObject("customer_id", UUID.class),
                                        rs.getString("email")),
                        Timestamp.from(now));
        if (pending.isEmpty()) {
            return Outcome.NONE;
        }
        var notification = pending.getFirst();
        if (notification.email() == null) {
            recordFailure(notification, now, "contact inconnu");
            return Outcome.SKIPPED;
        }
        var email =
                recipient(notification.customerId())
                        // Les boîtes admin n'ont pas de contact : adresse dédiée
                        .orElse(notification.email());
        try {
            send(notification, email);
        } catch (RuntimeException | MessagingException exception) {
            recordFailure(notification, now, exception.getClass().getName());
            return Outcome.SMTP_FAILURE;
        }
        jdbc.update(
                "UPDATE notifications SET status = 'SENT', sent_at = ? WHERE id = ?",
                Timestamp.from(now),
                notification.id());
        return Outcome.SENT;
    }

    private void send(PendingNotification notification, String email) throws MessagingException {
        var context = new Context();
        context.setVariable("subject", notification.subject());
        context.setVariable("content", notification.content());
        var html = templateEngine.process("mail/notification", context);
        var message = mailSender.createMimeMessage();
        var helper = new MimeMessageHelper(message, "UTF-8");
        helper.setFrom(from);
        helper.setTo(email);
        helper.setSubject(notification.subject());
        helper.setText(html, true);
        mailSender.send(message);
    }

    private void recordFailure(PendingNotification notification, Instant now, String reason) {
        int attempts = notification.attempts() + 1;
        var delay = BASE_DELAY.multipliedBy(1L << Math.min(notification.attempts(), MAX_SHIFT));
        if (delay.compareTo(MAX_DELAY) > 0) {
            delay = MAX_DELAY;
        }
        var abandoned = attempts >= maxAttempts;
        jdbc.update(
                "UPDATE notifications SET status = ?, attempts = ?, next_attempt_at = ? WHERE id ="
                        + " ?",
                abandoned ? "FAILED" : "PENDING",
                attempts,
                Timestamp.from(now.plus(delay)),
                notification.id());
        if (abandoned) {
            // Échec définitif : tous les essais ont échoué, l'email ne partira jamais
            meters.counter("bankflow.notifications.failed").increment();
            log.error(
                    "Notification {} abandonnée après {} essais ({})",
                    notification.id(),
                    attempts,
                    reason);
        } else {
            log.warn(
                    "Envoi de la notification {} en échec (essai {}) : {}",
                    notification.id(),
                    attempts,
                    reason);
        }
    }

    /** Adresse d'une boîte admin, ou vide pour une notification client (contact joint). */
    private Optional<String> recipient(UUID customerId) {
        if (AdminInbox.ALL.equals(customerId)) {
            return Optional.of(adminEmail);
        }
        if (AdminInbox.DEMO.equals(customerId)) {
            return Optional.of(demoAdminEmail);
        }
        return Optional.empty();
    }

    private record PendingNotification(
            UUID id, String subject, String content, int attempts, UUID customerId, String email) {}
}
