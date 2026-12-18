package com.bankflow.auth.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.auth.AuthApiTestSupport;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consommation de {@code OnboardingFailed} de bout en bout : l'utilisateur est désactivé, ses
 * refresh tokens révoqués et sa connexion refusée avec un message explicite.
 */
@AutoConfigureMetrics
class OnboardingFailureConsumerIntegrationTests extends AuthApiTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void unEchecDOnboardingDesactiveLUtiisateurEtRefuseSaConnexionAvec403() throws Exception {
        var email = generateUniqueEmail();
        var userId = parseJson(register(email, VALID_PASSWORD)).get("id").asString();
        assertThat(postJson("/auth/login", buildCredentials(email, VALID_PASSWORD)).statusCode())
                .isEqualTo(200);

        sendOnboardingFailed(UUID.randomUUID().toString(), userId);

        awaitDisabled(userId);
        assertThat(revokedTokenCount(userId)).isEqualTo(1);

        var login = postJson("/auth/login", buildCredentials(email, VALID_PASSWORD));
        assertThat(login.statusCode()).isEqualTo(403);
        var body = parseJson(login);
        assertThat(body.get("code").asString()).isEqualTo("ONBOARDING_FAILED");
        assertThat(body.get("detail").asString())
                .isEqualTo("L'ouverture de votre compte n'a pas abouti. Contactez un conseiller.");

        var wrongPassword =
                postJson("/auth/login", buildCredentials(email, "mauvais-mot-de-passe"));
        assertThat(wrongPassword.statusCode()).isEqualTo(401);
        assertThat(parseJson(wrongPassword).path("code").isMissingNode()).isTrue();
    }

    @Test
    void unMessageRelivreNeDesactivePasDeuxFois() throws Exception {
        var email = generateUniqueEmail();
        var userId = parseJson(register(email, VALID_PASSWORD)).get("id").asString();
        var sagaId = UUID.randomUUID().toString();

        sendOnboardingFailed(sagaId, userId);
        sendOnboardingFailed(sagaId, userId);

        awaitDisabled(userId);
        assertThat(revokedTokenCount(userId)).isZero();
    }

    @Test
    void unCompteDeDemonstrationNestJamaisDesactive() throws Exception {
        var userId =
                jdbcTemplate
                        .queryForObject(
                                "SELECT id FROM users WHERE demo = true LIMIT 1", UUID.class)
                        .toString();

        sendOnboardingFailed(UUID.randomUUID().toString(), userId);

        Thread.sleep(2000);
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT enabled FROM users WHERE id = ?",
                                Boolean.class,
                                UUID.fromString(userId)))
                .isTrue();
    }

    @Test
    void unMessageIllisibleVaEnDltEtEstCompte() throws Exception {
        var garbage = "pas du json {" + UUID.randomUUID();
        kafkaTemplate.send(OnboardingFailureConsumer.TOPIC, "tests", garbage).get();

        assertThat(awaitDeadLetter(garbage)).isTrue();
        // Chaque message envoyé en DLT incrémente le compteur avec son topic de destination
        assertThat(prometheus())
                .contains("bankflow_dlt_messages_total{topic=\"bank.onboarding-failures.DLT\"}");
    }

    /** Sortie du point Prometheus du service, accessible sans jeton. */
    private String prometheus() throws Exception {
        var response = send(buildRequest("/actuator/prometheus"));
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    /** Lit le DLT jusqu'à y trouver cette valeur (attente bornée). */
    private boolean awaitDeadLetter(String value) throws InterruptedException {
        var properties =
                java.util.Map.<String, Object>of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafkaTemplate
                                .getProducerFactory()
                                .getConfigurationProperties()
                                .get(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-dlt-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest");
        try (var consumer =
                new KafkaConsumer<>(
                        properties, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(java.util.List.of(OnboardingFailureConsumer.TOPIC + ".DLT"));
            var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (value.equals(record.value())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void sendOnboardingFailed(String sagaId, String userId) throws Exception {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("sagaId", sagaId);
        payload.put("userId", userId);
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("eventId", UUID.randomUUID());
        envelope.put("eventType", "OnboardingFailed");
        envelope.put("eventVersion", 1);
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("producer", "customer-service");
        envelope.put("payload", payload);
        kafkaTemplate
                .send(OnboardingFailureConsumer.TOPIC, userId, JSON.writeValueAsString(envelope))
                .get();
    }

    private void awaitDisabled(String userId) throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var reason =
                    jdbcTemplate.query(
                            "SELECT disabled_reason FROM users WHERE id = ?",
                            (rs, index) -> rs.getString(1),
                            UUID.fromString(userId));
            if (!reason.isEmpty() && "ONBOARDING_FAILED".equals(reason.get(0))) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Utilisateur " + userId + " jamais désactivé pour onboarding");
    }

    private int revokedTokenCount(String userId) {
        var count =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS"
                                + " NOT NULL",
                        Integer.class,
                        UUID.fromString(userId));
        return count == null ? 0 : count;
    }
}
