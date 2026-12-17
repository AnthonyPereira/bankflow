package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;

@AutoConfigureMetrics
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BankingEventsIntegrationTests extends NotificationTestSupport {

    @Autowired
    @Qualifier("kafkaContainer")
    private org.testcontainers.kafka.KafkaContainer kafkaContainer;

    @Value("${local.server.port}")
    private int port;

    @Test
    void unDepotEnregistreUneNotificationPuisEnvoieLEmail() throws Exception {
        var customerId = UUID.randomUUID();
        var email = "depot-" + customerId + "@bankflow.test";
        publishCustomer(customerId, email, T1, "CustomerCreated");
        awaitTrue(() ->
                jdbc.queryForObject(
                                "SELECT count(*) FROM customer_contacts WHERE customer_id = ?",
                                Integer.class,
                                customerId)
                        == 1);

        var accountId = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId));

        awaitTrue(() -> "SENT".equals(notificationStatus(customerId, "DEPOSIT_COMPLETED")));
        awaitTrue(() -> mailSubjectsFor(email).contains("Dépôt de 150,00 EUR effectué"));
    }

    @Test
    void leMemeMessagePublieDeuxFoisNeCreeQuUneNotification() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        var message = depositMessage(UUID.randomUUID(), accountId, customerId);
        send("bank.transactions", accountId.toString(), message);
        send("bank.transactions", accountId.toString(), message);
        awaitTrue(() -> countNotifications(customerId) >= 1);

        // Marqueur : traité après les deux envois précédents (même partition)
        var markerCustomer = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, markerCustomer));
        awaitTrue(() -> countNotifications(markerCustomer) == 1);

        assertThat(countNotifications(customerId)).isEqualTo(1);
    }

    @Test
    void unVirementNotifieLEmetteurEtLeBeneficiaire() throws Exception {
        var source = UUID.randomUUID();
        var destination = UUID.randomUUID();
        send(
                "bank.transfers",
                UUID.randomUUID().toString(),
                transferMessage(UUID.randomUUID(), source, destination));

        awaitTrue(() -> notificationStatus(source, "TRANSFER_SENT") != null);
        awaitTrue(() -> notificationStatus(destination, "TRANSFER_RECEIVED") != null);
    }

    @Test
    void uneCompensationEstIgnoreeSansNotificationNiDlt() throws Exception {
        var compensationEventId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                compensationMessage(compensationEventId, accountId, customerId, "DEPOSIT", T1));

        // Marqueur : traité après la compensation (même partition, même clé)
        var markerCustomer = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, markerCustomer));
        awaitTrue(() -> notificationStatus(markerCustomer, "DEPOSIT_COMPLETED") != null);

        assertThat(countNotifications(customerId)).isZero();
        assertThat(readDlt("bank.transactions.DLT"))
                .noneMatch(message -> message.contains(compensationEventId.toString()));
    }

    @Test
    void unMessageIllisibleVaEnDltEtLeSuivantEstTraite() throws Exception {
        var key = UUID.randomUUID().toString();
        var garbage = "pas du json {" + key;
        send("bank.transactions", key, garbage);

        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId));

        awaitTrue(() -> countNotifications(customerId) == 1);
        awaitTrue(() -> readDlt("bank.transactions.DLT").contains(garbage));
        // Chaque message envoyé en DLT incrémente le compteur avec son topic de destination
        assertThat(prometheus())
                .contains("bankflow_dlt_messages_total{topic=\"bank.transactions.DLT\"}");
    }

    /** Sortie du point Prometheus du service, accessible sans jeton. */
    private String prometheus() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var response =
                    client.send(
                            HttpRequest.newBuilder(
                                            URI.create(
                                                    "http://127.0.0.1:"
                                                            + port
                                                            + "/actuator/prometheus"))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        }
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
            var values = new ArrayList<String>();
            for (int i = 0; i < 5; i++) {
                consumer.poll(Duration.ofSeconds(1)).forEach(record -> values.add(record.value()));
            }
            return values;
        }
    }
}
