package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import com.bankflow.notification.domain.notification.AdminInbox;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Alertes de fraude ({@code bank.fraud-alerts}) transformées en notifications pour le client et
 * pour les boîtes de réception des administrateurs (ADR-008, BF-015).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FraudAlertEventsIntegrationTests extends NotificationTestSupport {

    @Autowired
    @Qualifier("kafkaContainer")
    private org.testcontainers.kafka.KafkaContainer kafkaContainer;

    @BeforeEach
    void viderLesBoitesAdmin() {
        // Les boîtes admin sont partagées : elles sont vidées avant chaque test
        jdbc.update(
                "DELETE FROM notifications WHERE customer_id IN (?, ?)",
                AdminInbox.ALL,
                AdminInbox.DEMO);
    }

    @Test
    void unClientNonDemoGenereDeuxNotifications() throws Exception {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        insertContact(customerId, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                customerId.toString(),
                buildFraudMessage(eventId, customerId, "HIGH_AMOUNT", false));

        awaitTrue(() -> notificationStatus(customerId, "FRAUD_ALERT") != null);

        assertThat(countNotifications(customerId)).isEqualTo(1);
        assertThat(notificationSubject(customerId, "FRAUD_ALERT"))
                .isEqualTo("Alerte de sécurité sur votre compte");
        assertThat(readContent(customerId, "FRAUD_ALERT"))
                .isEqualTo(
                        "Un virement d'un montant élevé a été signalé et attend la validation de"
                                + " votre conseiller. Si vous n'en êtes pas à l'origine, contactez"
                                + " votre conseiller.");
        assertThat(countInboxNotifications(AdminInbox.ALL, eventId)).isEqualTo(1);
        assertThat(readContent(AdminInbox.ALL, "ADMIN_FRAUD_ALERT"))
                .isEqualTo("Virement de 6000,00 EUR signalé par la règle HIGH_AMOUNT");
        assertThat(countInboxNotifications(AdminInbox.DEMO, eventId)).isZero();
    }

    @Test
    void unClientDemoGenereTroisNotifications() throws Exception {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        insertDemoContact(customerId, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                customerId.toString(),
                buildFraudMessage(eventId, customerId, "RAPID_SUCCESSION", true));

        awaitTrue(() -> notificationStatus(customerId, "FRAUD_ALERT") != null);

        assertThat(readContent(customerId, "FRAUD_ALERT"))
                .isEqualTo(
                        "Plusieurs opérations ont été effectuées en très peu de temps sur vos"
                                + " comptes. Si vous n'en êtes pas à l'origine, contactez votre"
                                + " conseiller.");
        assertThat(countInboxNotifications(AdminInbox.ALL, eventId)).isEqualTo(1);
        assertThat(countInboxNotifications(AdminInbox.DEMO, eventId)).isEqualTo(1);
        assertThat(readContent(AdminInbox.DEMO, "ADMIN_FRAUD_ALERT"))
                .isEqualTo("Virement de 6000,00 EUR signalé par la règle RAPID_SUCCESSION");
    }

    @Test
    void leMemeEvenementPublieDeuxFoisNeCreePasDeDoublon() throws Exception {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        insertContact(customerId, UUID.randomUUID());
        var message = buildFraudMessage(eventId, customerId, "CUMULATIVE_AMOUNT", false);
        send("bank.fraud-alerts", customerId.toString(), message);
        send("bank.fraud-alerts", customerId.toString(), message);
        awaitTrue(() -> notificationStatus(customerId, "FRAUD_ALERT") != null);

        // Marqueur : traité après les deux envois précédents (même partition, même clé)
        var markerCustomer = UUID.randomUUID();
        insertContact(markerCustomer, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                markerCustomer.toString(),
                buildFraudMessage(UUID.randomUUID(), markerCustomer, "CUMULATIVE_AMOUNT", false));
        awaitTrue(() -> notificationStatus(markerCustomer, "FRAUD_ALERT") != null);

        assertThat(countNotifications(customerId)).isEqualTo(1);
        assertThat(countInboxNotifications(AdminInbox.ALL, eventId)).isEqualTo(1);
        assertThat(countInboxNotifications(AdminInbox.DEMO, eventId)).isZero();
    }

    @Test
    void unCodeDeRegleInconnuVaEnDlt() throws Exception {
        var customerId = UUID.randomUUID();
        insertContact(customerId, UUID.randomUUID());
        var message = buildFraudMessage(UUID.randomUUID(), customerId, "REGLE_INCONNUE", false);
        send("bank.fraud-alerts", customerId.toString(), message);

        var markerCustomer = UUID.randomUUID();
        insertContact(markerCustomer, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                markerCustomer.toString(),
                buildFraudMessage(UUID.randomUUID(), markerCustomer, "HIGH_AMOUNT", false));
        awaitTrue(() -> notificationStatus(markerCustomer, "FRAUD_ALERT") != null);

        assertThat(countNotifications(customerId)).isZero();
        awaitTrue(() -> readDlt("bank.fraud-alerts.DLT").contains(message));
    }

    @Test
    void uneAlerteTropAncienneEstIgnoree() throws Exception {
        var customerId = UUID.randomUUID();
        insertContact(customerId, UUID.randomUUID());
        // Plus vieille que bankflow.notifications.fraud-alert-max-age (7 jours)
        var message =
                buildFraudMessage(
                        UUID.randomUUID(),
                        customerId,
                        "HIGH_AMOUNT",
                        false,
                        Instant.now().minus(Duration.ofDays(8)));
        send("bank.fraud-alerts", customerId.toString(), message);

        // Marqueur : la consommation continue après l'alerte ignorée
        var markerCustomer = UUID.randomUUID();
        var markerEventId = UUID.randomUUID();
        insertContact(markerCustomer, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                markerCustomer.toString(),
                buildFraudMessage(markerEventId, markerCustomer, "HIGH_AMOUNT", false));
        awaitTrue(() -> notificationStatus(markerCustomer, "FRAUD_ALERT") != null);

        assertThat(countNotifications(customerId)).isZero();
        assertThat(countInboxNotifications(AdminInbox.ALL, markerEventId)).isEqualTo(1);
        assertThat(countInboxNotifications(AdminInbox.DEMO, markerEventId)).isZero();
    }

    /** Notifications d'une boîte admin pour un événement précis : la boîte est partagée. */
    private int countInboxNotifications(UUID inbox, UUID eventId) {
        var count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM notifications WHERE customer_id = ? AND event_id = ?",
                        Long.class,
                        inbox,
                        eventId);
        return count != null ? count.intValue() : 0;
    }

    /** Insère un contact de client de démonstration. */
    private void insertDemoContact(UUID customerId, UUID userId) {
        jdbc.update(
                "INSERT INTO customer_contacts (customer_id, user_id, email, demo, updated_at)"
                        + " VALUES (?, ?, ?, TRUE, now())",
                customerId,
                userId,
                "client-" + customerId + "@bankflow.test");
    }

    private String readContent(UUID customerId, String type) {
        return jdbc.queryForObject(
                "SELECT content FROM notifications WHERE customer_id = ? AND type = ?",
                String.class,
                customerId,
                type);
    }

    /** Message d'alerte récent (l'alerte doit passer le filtre d'ancienneté). */
    private String buildFraudMessage(UUID eventId, UUID customerId, String ruleCode, boolean demo) {
        return buildFraudMessage(
                eventId, customerId, ruleCode, demo, Instant.now().minusSeconds(60));
    }

    private String buildFraudMessage(
            UUID eventId, UUID customerId, String ruleCode, boolean demo, Instant occurredAt) {
        var demoField = demo ? "\"demo\":true," : "";
        return """
        {"eventId":"%s","eventType":"FraudAlertDetected","eventVersion":1,\
        "occurredAt":"%s","producer":"analytics-fraud-service","payload":{\
        "alertId":"%s","customerId":"%s","ruleCode":"%s","severity":"HIGH",%s\
        "description":"Virement de 6000,00 EUR signalé par la règle %s"}}\
        """
                .formatted(
                        eventId,
                        occurredAt,
                        UUID.randomUUID(),
                        customerId,
                        ruleCode,
                        demoField,
                        ruleCode);
    }

    private List<String> readDlt(String topic) {
        var config =
                Map.<String, Object>of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafkaContainer.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class);
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            consumer.subscribe(List.of(topic));
            var values = new java.util.ArrayList<String>();
            for (int i = 0; i < 5; i++) {
                consumer.poll(Duration.ofSeconds(1)).forEach(record -> values.add(record.value()));
            }
            return values;
        }
    }
}
