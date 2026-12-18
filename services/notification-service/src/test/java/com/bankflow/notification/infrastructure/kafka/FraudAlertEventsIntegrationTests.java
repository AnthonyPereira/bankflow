package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import com.bankflow.notification.domain.notification.AdminInbox;
import java.time.Duration;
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
        insertContact(customerId, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                customerId.toString(),
                fraudMessage(UUID.randomUUID(), customerId, "HIGH_AMOUNT"));

        awaitTrue(() -> notificationStatus(customerId, "FRAUD_ALERT") != null);

        assertThat(countNotifications(customerId)).isEqualTo(1);
        assertThat(notificationSubject(customerId, "FRAUD_ALERT"))
                .isEqualTo("Alerte de sécurité sur votre compte");
        assertThat(contentFor(customerId, "FRAUD_ALERT"))
                .isEqualTo(
                        "Un virement d'un montant élevé a été signalé et attend la validation de"
                                + " votre conseiller. Si vous n'en êtes pas à l'origine, contactez"
                                + " votre conseiller.");
        assertThat(countNotifications(AdminInbox.ALL)).isEqualTo(1);
        assertThat(contentFor(AdminInbox.ALL, "ADMIN_FRAUD_ALERT"))
                .isEqualTo("Virement de 6000,00 EUR signalé par la règle HIGH_AMOUNT");
        assertThat(countNotifications(AdminInbox.DEMO)).isZero();
    }

    @Test
    void unClientDemoGenereTroisNotifications() throws Exception {
        var customerId = UUID.randomUUID();
        insertDemoContact(customerId, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                customerId.toString(),
                fraudMessage(UUID.randomUUID(), customerId, "RAPID_SUCCESSION"));

        awaitTrue(() -> notificationStatus(customerId, "FRAUD_ALERT") != null);

        assertThat(contentFor(customerId, "FRAUD_ALERT"))
                .isEqualTo(
                        "Plusieurs opérations ont été effectuées en très peu de temps sur vos"
                                + " comptes. Si vous n'en êtes pas à l'origine, contactez votre"
                                + " conseiller.");
        assertThat(countNotifications(AdminInbox.ALL)).isEqualTo(1);
        assertThat(countNotifications(AdminInbox.DEMO)).isEqualTo(1);
        assertThat(contentFor(AdminInbox.DEMO, "ADMIN_FRAUD_ALERT"))
                .isEqualTo("Virement de 6000,00 EUR signalé par la règle RAPID_SUCCESSION");
    }

    @Test
    void leMemeEvenementPublieDeuxFoisNeCreePasDeDoublon() throws Exception {
        var customerId = UUID.randomUUID();
        insertContact(customerId, UUID.randomUUID());
        var message = fraudMessage(UUID.randomUUID(), customerId, "CUMULATIVE_AMOUNT");
        send("bank.fraud-alerts", customerId.toString(), message);
        send("bank.fraud-alerts", customerId.toString(), message);
        awaitTrue(() -> notificationStatus(customerId, "FRAUD_ALERT") != null);

        // Marqueur : traité après les deux envois précédents (même partition, même clé)
        var markerCustomer = UUID.randomUUID();
        insertContact(markerCustomer, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                markerCustomer.toString(),
                fraudMessage(UUID.randomUUID(), markerCustomer, "CUMULATIVE_AMOUNT"));
        awaitTrue(() -> notificationStatus(markerCustomer, "FRAUD_ALERT") != null);

        assertThat(countNotifications(customerId)).isEqualTo(1);
        assertThat(countNotifications(AdminInbox.ALL)).isEqualTo(1);
        assertThat(countNotifications(AdminInbox.DEMO)).isZero();
    }

    @Test
    void unCodeDeRegleInconnuVaEnDlt() throws Exception {
        var customerId = UUID.randomUUID();
        insertContact(customerId, UUID.randomUUID());
        var message = fraudMessage(UUID.randomUUID(), customerId, "REGLE_INCONNUE");
        send("bank.fraud-alerts", customerId.toString(), message);

        var markerCustomer = UUID.randomUUID();
        insertContact(markerCustomer, UUID.randomUUID());
        send(
                "bank.fraud-alerts",
                markerCustomer.toString(),
                fraudMessage(UUID.randomUUID(), markerCustomer, "HIGH_AMOUNT"));
        awaitTrue(() -> notificationStatus(markerCustomer, "FRAUD_ALERT") != null);

        assertThat(countNotifications(customerId)).isZero();
        awaitTrue(() -> readDlt("bank.fraud-alerts.DLT").contains(message));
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

    private String contentFor(UUID customerId, String type) {
        return jdbc.queryForObject(
                "SELECT content FROM notifications WHERE customer_id = ? AND type = ?",
                String.class,
                customerId,
                type);
    }

    private String fraudMessage(UUID eventId, UUID customerId, String ruleCode) {
        return """
        {"eventId":"%s","eventType":"FraudAlertDetected","eventVersion":1,\
        "occurredAt":"%s","producer":"analytics-fraud-service","payload":{\
        "alertId":"%s","customerId":"%s","ruleCode":"%s","severity":"HIGH",\
        "description":"Virement de 6000,00 EUR signalé par la règle %s"}}\
        """
                .formatted(eventId, T1, UUID.randomUUID(), customerId, ruleCode, ruleCode);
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
