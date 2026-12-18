package com.bankflow.customer.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.customer.CustomerApiTestSupport;
import com.bankflow.customer.domain.customer.CustomerStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMetrics
class UserRegisteredConsumerIntegrationTests extends CustomerApiTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired private UserRegisteredConsumer consumer;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private KafkaContainer kafka;

    @Test
    void unUserRegisteredCreeLeClientEtPublieCustomerCreated() throws Exception {
        var userId = UUID.randomUUID();
        var email = generateUniqueEmail();

        sendUserRegistered(userId, "  " + email.toUpperCase() + " ", null);

        var customer = awaitCustomer(userId);
        assertThat(customer.getEmail()).isEqualTo(email);
        assertThat(customer.getStatus()).isEqualTo(CustomerStatus.ACTIVE);
        assertThat(customer.isDemo()).isFalse();
        var events =
                awaitEvents("bank.customers", customer.getId().toString(), "CustomerCreated", 1);
        var envelope = events.get(0);
        assertThat(envelope.get("eventId").asString()).isNotBlank();
        assertThat(envelope.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(envelope.get("occurredAt").asString()).isNotBlank();
        assertThat(envelope.get("producer").asString()).isEqualTo("customer-service");
        var payload = envelope.get("payload");
        assertThat(payload.get("customerId").asString()).isEqualTo(customer.getId().toString());
        assertThat(payload.get("userId").asString()).isEqualTo(userId.toString());
        assertThat(payload.get("email").asString()).isEqualTo(email);
        assertThat(payload.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(payload.get("demo").asBoolean()).isFalse();
    }

    @Test
    void lAbsenceDuChampDemoDonneUnClientOrdinaire() throws Exception {
        var userId = UUID.randomUUID();

        sendUserRegistered(userId, generateUniqueEmail(), null);

        assertThat(awaitCustomer(userId).isDemo()).isFalse();
    }

    @Test
    void demoVraiCreeUnClientDeDemonstration() throws Exception {
        var userId = UUID.randomUUID();

        sendUserRegistered(userId, generateUniqueEmail(), true);

        assertThat(awaitCustomer(userId).isDemo()).isTrue();
    }

    @Test
    void lePremierMessageRejoueNeCreePasDeDoublonMaisRepublieCustomerCreated() throws Exception {
        var userId = UUID.randomUUID();
        var email = generateUniqueEmail();
        sendUserRegistered(userId, email, null);
        var customer = awaitCustomer(userId);

        sendUserRegistered(userId, email, null);

        var events =
                awaitEvents("bank.customers", customer.getId().toString(), "CustomerCreated", 2);
        assertThat(events).hasSize(2);
        assertThat(customerRepository.findAll().stream().filter(c -> c.getUserId().equals(userId)))
                .hasSize(1);
    }

    @Test
    void demoVraiSurUnClientExistantLePasseEnDemonstrationMaisJamaisLInverse() throws Exception {
        var userId = UUID.randomUUID();
        var email = generateUniqueEmail();
        sendUserRegistered(userId, email, null);
        var customer = awaitCustomer(userId);
        assertThat(customer.isDemo()).isFalse();

        sendUserRegistered(userId, email, true);
        awaitEvents("bank.customers", customer.getId().toString(), "CustomerCreated", 2);
        assertThat(customerRepository.findByUserId(userId).orElseThrow().isDemo()).isTrue();

        sendUserRegistered(userId, email, false);
        awaitEvents("bank.customers", customer.getId().toString(), "CustomerCreated", 3);
        assertThat(customerRepository.findByUserId(userId).orElseThrow().isDemo()).isTrue();
    }

    @Test
    void deuxMessagesConcurrentsPourLeMemeUtilisateurDonnentUnSeulClient() throws Exception {
        var userId = UUID.randomUUID();
        var email = generateUniqueEmail();
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(4);
        try {
            var tasks = new ArrayList<Future<?>>();
            for (var i = 0; i < 4; i++) {
                var value = buildEnvelope("UserRegistered", 1, userId, email, null);
                tasks.add(
                        pool.submit(() -> {
                            start.await();
                            consumer.consume(
                                    new ConsumerRecord<>(
                                            "bank.users", 0, 0L, userId.toString(), value));
                            return null;
                        }));
            }
            start.countDown();
            for (var task : tasks) {
                task.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(customerRepository.findAll().stream().filter(c -> c.getUserId().equals(userId)))
                .hasSize(1);
        var customerId = customerRepository.findByUserId(userId).orElseThrow().getId();
        assertThat(awaitEvents("bank.customers", customerId.toString(), "CustomerCreated", 1))
                .isNotEmpty();
    }

    @Test
    void unMessageInvalideArriveEnDltEtLeSuivantEstTraite() throws Exception {
        var userId = UUID.randomUUID();
        var illisible = "ceci n'est pas du JSON " + UUID.randomUUID();
        kafkaTemplate.send("bank.users", "cle-illisible", illisible).get();
        kafkaTemplate
                .send(
                        "bank.users",
                        "cle-version",
                        buildEnvelope("UserRegistered", 2, userId, generateUniqueEmail(), null))
                .get();

        sendUserRegistered(userId, generateUniqueEmail(), null);

        assertThat(awaitCustomer(userId).getUserId()).isEqualTo(userId);
        assertThat(awaitDeadLetters("bank.users.DLT", illisible)).isTrue();
        // Chaque message envoyé en DLT incrémente le compteur avec son topic de destination

    }

    @Test
    void leMemeMessageRecuDeuxFoisNeCreeQuUnClientEtUneLigneProcessedEvents() throws Exception {
        var eventId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var value =
                buildEnvelope(eventId, "UserRegistered", 1, userId, generateUniqueEmail(), null);

        consumer.consume(new ConsumerRecord<>("bank.users", 0, 0L, userId.toString(), value));
        consumer.consume(new ConsumerRecord<>("bank.users", 0, 1L, userId.toString(), value));

        assertThat(customerRepository.findAll().stream().filter(c -> c.getUserId().equals(userId)))
                .hasSize(1);
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM processed_events WHERE event_id = ?",
                                Integer.class,
                                eventId))
                .isEqualTo(1);
    }

    @Test
    void unEvenementRepublieAvecUnNouvelEventIdNeCreePasDeSecondClient() throws Exception {
        var userId = UUID.randomUUID();
        var email = generateUniqueEmail();
        sendUserRegistered(userId, email, null);
        var customer = awaitCustomer(userId);

        sendUserRegistered(userId, email, null);

        awaitEvents("bank.customers", customer.getId().toString(), "CustomerCreated", 2);
        assertThat(customerRepository.findAll().stream().filter(c -> c.getUserId().equals(userId)))
                .hasSize(1);
    }

    /** Sortie du point Prometheus du service, accessible sans jeton. */
    private String prometheus() throws Exception {
        var response = get("/actuator/prometheus", null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    /** Lit le DLT jusqu'à y trouver cette valeur (attente bornée). */
    private boolean awaitDeadLetters(String topic, String value) {
        var properties =
                Map.<String, Object>of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafka.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-dlt-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest");
        try (var dltConsumer =
                new KafkaConsumer<>(
                        properties, new StringDeserializer(), new StringDeserializer())) {
            dltConsumer.subscribe(List.of(topic));
            var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : dltConsumer.poll(Duration.ofMillis(500))) {
                    if (value.equals(record.value())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void sendUserRegistered(UUID userId, String email, Boolean demo) throws Exception {
        kafkaTemplate
                .send(
                        "bank.users",
                        userId.toString(),
                        buildEnvelope("UserRegistered", 1, userId, email, demo))
                .get();
    }

    private static String buildEnvelope(
            String eventType, int version, UUID userId, String email, Boolean demo) {
        return buildEnvelope(UUID.randomUUID(), eventType, version, userId, email, demo);
    }

    private static String buildEnvelope(
            UUID eventId, String eventType, int version, UUID userId, String email, Boolean demo) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("userId", userId);
        payload.put("email", email);
        if (demo != null) {
            payload.put("demo", demo);
        }
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("eventId", eventId);
        envelope.put("eventType", eventType);
        envelope.put("eventVersion", version);
        envelope.put("occurredAt", Instant.now());
        envelope.put("producer", "auth-service");
        envelope.put("payload", payload);
        return JSON.writeValueAsString(envelope);
    }
}
