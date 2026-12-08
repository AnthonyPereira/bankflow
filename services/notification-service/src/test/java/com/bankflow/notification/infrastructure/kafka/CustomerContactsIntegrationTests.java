package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import com.bankflow.notification.domain.contact.CustomerContactRepository;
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

class CustomerContactsIntegrationTests extends NotificationTestSupport {

    @Autowired private CustomerContactRepository contacts;

    @Autowired
    @Qualifier("kafkaContainer")
    private org.testcontainers.kafka.KafkaContainer kafkaContainer;

    @Test
    void leUserIdDeLEvenementEstEnregistre() throws Exception {
        var customerId = UUID.randomUUID();
        var userId = UUID.randomUUID();

        publishCustomer(customerId, userId, "uid@bankflow.test", T1, "CustomerCreated");

        awaitTrue(() -> contacts.findByUserId(userId).isPresent());
        assertThat(contacts.findByUserId(userId).orElseThrow().getCustomerId())
                .isEqualTo(customerId);
    }

    @Test
    void unEvenementSansUserIdVaEnDlt() throws Exception {
        var customerId = UUID.randomUUID();
        var message =
                """
                {"eventId":"%s","eventType":"CustomerCreated","eventVersion":1,\
                "occurredAt":"%s","producer":"customer-service","payload":{\
                "customerId":"%s","email":"sans-user@bankflow.test","status":"ACTIVE"}}\
                """
                        .formatted(UUID.randomUUID(), T1, customerId);
        send("bank.customers", customerId.toString(), message);

        awaitTrue(() -> readDlt("bank.customers.DLT").contains(message));
        assertThat(contacts.findById(customerId)).isEmpty();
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
