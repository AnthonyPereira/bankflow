package com.bankflow.notification;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.ObjectMapper;

/** Socle des tests d'intégration : Kafka, PostgreSQL et Mailpit réels, publication d'événements. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
public abstract class NotificationTestSupport {

    protected static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");

    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired protected KafkaTemplate<String, String> kafka;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ObjectMapper objectMapper;

    @Autowired
    @Qualifier("mailpitContainer")
    private GenericContainer<?> mailpit;

    protected void publishCustomer(UUID customerId, String email, Instant occurredAt, String type)
            throws Exception {
        publishCustomer(customerId, UUID.randomUUID(), email, occurredAt, type);
    }

    protected void publishCustomer(
            UUID customerId, UUID userId, String email, Instant occurredAt, String type)
            throws Exception {
        var envelope =
                """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"%s",\
                "producer":"customer-service","payload":{"customerId":"%s","userId":"%s",\
                "email":"%s","status":"ACTIVE"}}\
                """
                        .formatted(UUID.randomUUID(), type, occurredAt, customerId, userId, email);
        kafka.send("bank.customers", customerId.toString(), envelope).get(10, TimeUnit.SECONDS);
    }

    /** Insère directement un contact avec son userId. */
    protected void insertContact(UUID customerId, UUID userId) {
        jdbc.update(
                "INSERT INTO customer_contacts (customer_id, user_id, email, demo, updated_at)"
                        + " VALUES (?, ?, ?, FALSE, now())",
                customerId,
                userId,
                "client-" + customerId + "@bankflow.test");
    }

    /** Insère directement une notification déjà envoyée, lue ou non. */
    protected UUID insertNotification(UUID customerId, Instant createdAt, boolean read) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO notifications (id, customer_id, event_id, type, subject, content,"
                        + " status, attempts, next_attempt_at, read_at, created_at)"
                        + " VALUES (?, ?, ?, 'DEPOSIT_COMPLETED', 'Sujet', 'Contenu', 'SENT', 1,"
                        + " ?, ?, ?)",
                id,
                customerId,
                UUID.randomUUID(),
                java.sql.Timestamp.from(createdAt),
                read ? java.sql.Timestamp.from(createdAt) : null,
                java.sql.Timestamp.from(createdAt));
        return id;
    }

    protected String depositMessage(UUID eventId, UUID accountId, UUID customerId) {
        return """
        {"eventId":"%s","eventType":"DepositCompleted","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transactionId":"%s","accountId":"%s","customerId":"%s","amount":"150.00",\
        "currency":"EUR","balanceAfter":"650.00","performedByRole":"CLIENT"}}\
        """
                .formatted(eventId, T1, UUID.randomUUID(), accountId, customerId);
    }

    protected String compensationMessage(
            UUID eventId,
            UUID accountId,
            UUID customerId,
            String compensatedType,
            Instant originalOccurredAt) {
        return """
        {"eventId":"%s","eventType":"OperationCompensated","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transactionId":"%s","compensatedTransactionId":"%s","compensatedType":"%s",\
        "originalOccurredAt":"%s","accountId":"%s","customerId":"%s","amount":"150.00",\
        "currency":"EUR","performedByRole":"ADMIN"}}\
        """
                .formatted(
                        eventId,
                        T1,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        compensatedType,
                        originalOccurredAt,
                        accountId,
                        customerId);
    }

    protected String transferMessage(UUID eventId, UUID sourceCustomerId, UUID destinationId) {
        return """
        {"eventId":"%s","eventType":"TransferCompleted","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"20.50",\
        "currency":"EUR","performedByRole":"CLIENT"}}\
        """
                .formatted(
                        eventId,
                        T1,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        sourceCustomerId,
                        UUID.randomUUID(),
                        destinationId);
    }

    protected void send(String topic, String key, String value) throws Exception {
        kafka.send(topic, key, value).get(10, TimeUnit.SECONDS);
    }

    protected int countNotifications(UUID customerId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM notifications WHERE customer_id = ?",
                Integer.class,
                customerId);
    }

    protected String notificationStatus(UUID customerId, String type) {
        var rows =
                jdbc.queryForList(
                        "SELECT status FROM notifications WHERE customer_id = ? AND type = ?",
                        String.class,
                        customerId,
                        type);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /** Premier sujet de notification d'un client pour un type, ou nul s'il n'y en a pas. */
    protected String notificationSubject(UUID customerId, String type) {
        var rows =
                jdbc.queryForList(
                        "SELECT subject FROM notifications WHERE customer_id = ? AND type = ?"
                                + " ORDER BY created_at",
                        String.class,
                        customerId,
                        type);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    protected void awaitTrue(java.util.function.BooleanSupplier condition) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(100))
                .until(condition::getAsBoolean);
    }

    /** Sujets des emails reçus par Mailpit pour une adresse. */
    protected List<String> mailSubjectsFor(String address) {
        try {
            var url =
                    "http://%s:%d/api/v1/messages"
                            .formatted(
                                    mailpit.getHost(),
                                    mailpit.getMappedPort(
                                            TestcontainersConfiguration.MAILPIT_HTTP_PORT));
            var response =
                    http.send(
                            HttpRequest.newBuilder(URI.create(url)).build(),
                            HttpResponse.BodyHandlers.ofString());
            var subjects = new ArrayList<String>();
            for (var message : objectMapper.readTree(response.body()).path("messages")) {
                for (var to : message.path("To")) {
                    if (address.equals(to.path("Address").asString())) {
                        subjects.add(message.path("Subject").asString());
                    }
                }
            }
            return subjects;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
