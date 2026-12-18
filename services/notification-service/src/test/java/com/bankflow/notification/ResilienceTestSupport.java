package com.bankflow.notification;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.awaitility.Awaitility;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.DockerClientFactory;

/**
 * Socle des tests de résilience (BF-019) : chaque classe démarre SES PROPRES conteneurs
 * Testcontainers et fournit l'insertion directe de contacts et de notifications, la publication
 * d'événements et la création explicite des topics. La pause et la reprise d'un conteneur Docker
 * simulent la panne sans détruire ses ports mappés.
 */
@SpringBootTest
@ActiveProfiles("test")
public abstract class ResilienceTestSupport {

    protected static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired protected KafkaTemplate<String, String> kafka;
    @Autowired protected JdbcTemplate jdbc;

    /** Suspend le conteneur Docker : ses processus sont figés, ses ports restent mappés. */
    protected static void suspendreConteneur(String containerId) {
        DockerClientFactory.instance().client().pauseContainerCmd(containerId).exec();
    }

    /** Reprise du conteneur Docker après une suspension. */
    protected static void relancerConteneur(String containerId) {
        DockerClientFactory.instance().client().unpauseContainerCmd(containerId).exec();
    }

    /** Crée les topics écoutés par le service et leurs DLT avant le démarrage des consommateurs. */
    protected static void creerTopics(String bootstrapServers) {
        try (var admin = AdminClient.create(Map.of("bootstrap.servers", bootstrapServers))) {
            admin.createTopics(
                            java.util.List.of(
                                    new NewTopic("bank.transactions", 1, (short) 1),
                                    new NewTopic("bank.transfers", 1, (short) 1),
                                    new NewTopic("bank.transfer-reviews", 1, (short) 1),
                                    new NewTopic("bank.transfer-outcomes", 1, (short) 1),
                                    new NewTopic("bank.fraud-alerts", 1, (short) 1),
                                    new NewTopic("bank.transactions.DLT", 1, (short) 1),
                                    new NewTopic("bank.transfers.DLT", 1, (short) 1),
                                    new NewTopic("bank.fraud-alerts.DLT", 1, (short) 1)))
                    .all()
                    .get(30, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Insère un contact joignable pour un client. */
    protected void insererContact(UUID customerId) {
        jdbc.update(
                "INSERT INTO customer_contacts (customer_id, user_id, email, demo, updated_at)"
                        + " VALUES (?, ?, ?, FALSE, now())",
                customerId,
                UUID.randomUUID(),
                "client-" + customerId + "@bankflow.test");
    }

    /**
     * Insère une notification en attente d'envoi, prête dès maintenant ; renvoie son identifiant.
     */
    protected UUID insererNotificationPendante(UUID customerId, String subject) {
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

    /** Enveloppe DepositCompleted prête à publier sur bank.transactions. */
    protected String messageDepot(UUID eventId, UUID accountId, UUID customerId) {
        return """
        {"eventId":"%s","eventType":"DepositCompleted","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transactionId":"%s","accountId":"%s","customerId":"%s","amount":"150.00",\
        "currency":"EUR","balanceAfter":"650.00","performedByRole":"CLIENT"}}\
        """
                .formatted(eventId, T1, UUID.randomUUID(), accountId, customerId);
    }

    protected void publier(String topic, String key, String value) throws Exception {
        kafka.send(topic, key, value).get(10, TimeUnit.SECONDS);
    }

    protected int nombreNotifications(UUID customerId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM notifications WHERE customer_id = ?",
                Integer.class,
                customerId);
    }

    protected String statutNotification(UUID id) {
        return jdbc.queryForObject(
                "SELECT status FROM notifications WHERE id = ?", String.class, id);
    }

    protected void attendreQue(java.util.function.BooleanSupplier condition) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(100))
                .until(condition::getAsBoolean);
    }
}
