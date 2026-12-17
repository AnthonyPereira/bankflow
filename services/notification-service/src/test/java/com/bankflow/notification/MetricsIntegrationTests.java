package com.bankflow.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.application.notification.NotificationMailer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Le point Prometheus est public et expose le compteur d'échecs définitifs d'emails à nom figé.
 * L'échec est provoqué par une notification sans contact client, au dernier essai autorisé.
 */
@AutoConfigureMetrics
class MetricsIntegrationTests extends NotificationApiTestSupport {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private NotificationMailer mailer;

    @Value("${bankflow.notifications.max-attempts}")
    private int maxAttempts;

    @Test
    void prometheusEstPublicEtExposeLesMetriquesJvm() throws Exception {
        var response = call("GET", "/actuator/prometheus", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("jvm_");
        assertThat(response.body()).contains("kafka_consumer_fetch_manager_records_lag");
    }

    @Test
    void unEmailAbandonneEstCompteCommeEchecDefinitif() throws Exception {
        var customerId = UUID.randomUUID();
        var notificationId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO notifications (id, customer_id, event_id, type, subject, content,"
                        + " status, attempts, next_attempt_at, created_at)"
                        + " VALUES (?, ?, ?, 'DEPOSIT_COMPLETED', 'Test', 'Contenu de test',"
                        + " 'PENDING', ?, ?, ?)",
                notificationId,
                customerId,
                UUID.randomUUID(),
                maxAttempts - 1,
                Timestamp.from(Instant.now()),
                Timestamp.from(Instant.now()));

        mailer.sendPending();

        var status =
                jdbc.queryForObject(
                        "SELECT status FROM notifications WHERE id = ?::uuid",
                        String.class,
                        notificationId.toString());
        assertThat(status).isEqualTo("FAILED");
        assertThat(prometheus()).contains("bankflow_notifications_failed_total");
    }

    private String prometheus() throws Exception {
        var response = call("GET", "/actuator/prometheus", null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }
}
