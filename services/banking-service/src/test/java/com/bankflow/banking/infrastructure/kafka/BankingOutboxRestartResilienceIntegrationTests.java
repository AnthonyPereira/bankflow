package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.BankingServiceApplication;
import com.bankflow.banking.ResilienceTestSupport;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Résilience bancaire (BF-019-06) : le contexte Spring redémarre entre l'écriture d'un événement
 * dans l'outbox et sa publication. L'événement écrit avant l'arrêt part quand même après la
 * reprise, sans doublon ni perte. Conteneurs propres à cette classe, jamais ceux partagés.
 */
@Tag("resilience")
@Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@Testcontainers
class BankingOutboxRestartResilienceIntegrationTests extends ResilienceTestSupport {

    @Container
    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka-native:4.4.0"));

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

    /** Démarre l'application sur les conteneurs de la classe, sans compte de démonstration. */
    private static ConfigurableApplicationContext demarrerApplication() {
        return SpringApplication.run(
                BankingServiceApplication.class,
                "--spring.profiles.active=test",
                "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.kafka.bootstrap-servers=" + KAFKA.getBootstrapServers(),
                "--JWK_SET_URI=" + urlJwks,
                "--DEMO_ACCOUNTS_ENABLED=false");
    }

    private static String urlJwks;

    @Test
    void unEvenementEcritAvantLeRedemarrageEstPublieApresLaReprise() throws Exception {
        urlJwks = demarrerJwks();
        suspendreConteneur(KAFKA.getContainerId());
        UUID idEvenement;
        UUID accountId;
        try {
            var premiereVie = demarrerApplication();
            try {
                var jdbc = premiereVie.getBean(JdbcTemplate.class);
                var userId = UUID.randomUUID();
                jdbc.update(
                        "INSERT INTO customer_refs (customer_id, user_id, email, status,"
                                + " updated_at) VALUES (?, ?, ?, 'ACTIVE', now())",
                        UUID.randomUUID(),
                        userId,
                        userId + "@bankflow.test");
                var ouverture =
                        envoyer(
                                "POST",
                                "/accounts",
                                jeton(userId),
                                "{\"currency\":\"EUR\"}",
                                Map.of(),
                                premiereVie
                                        .getEnvironment()
                                        .getProperty("local.server.port", Integer.class));
                assertThat(ouverture.statusCode()).isEqualTo(201);
                accountId = UUID.fromString(json().readTree(ouverture.body()).get("id").asString());
                var depot =
                        envoyer(
                                "POST",
                                "/accounts/" + accountId + "/deposits",
                                jeton(userId),
                                "{\"amount\":\"60.00\"}",
                                Map.of(),
                                premiereVie
                                        .getEnvironment()
                                        .getProperty("local.server.port", Integer.class));
                assertThat(depot.statusCode()).isEqualTo(201);

                idEvenement =
                        jdbc.queryForObject(
                                "SELECT id FROM outbox_events WHERE event_type ="
                                        + " 'DepositCompleted' AND message_key = ?",
                                UUID.class,
                                accountId.toString());
                // L'événement est écrit dans l'outbox mais le broker suspendu l'empêche de partir
                assertThat(
                                jdbc.queryForObject(
                                        "SELECT status FROM outbox_events WHERE id = ?::uuid",
                                        String.class,
                                        idEvenement.toString()))
                        .isEqualTo("PENDING");
            } finally {
                premiereVie.close();
            }
        } finally {
            relancerConteneur(KAFKA.getContainerId());
        }

        // Le contexte redémarre : l'outbox reprend l'événement écrit avant l'arrêt
        var secondeVie = demarrerApplication();
        try {
            var jdbc = secondeVie.getBean(JdbcTemplate.class);
            var echeance = System.nanoTime() + 60_000_000_000L;
            String statut = null;
            while (System.nanoTime() < echeance && !"PUBLISHED".equals(statut)) {
                statut =
                        jdbc.queryForObject(
                                "SELECT status FROM outbox_events WHERE id = ?::uuid",
                                String.class,
                                idEvenement.toString());
                Thread.sleep(200);
            }
            assertThat(statut).isEqualTo("PUBLISHED");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM outbox_events WHERE event_type ="
                                            + " 'DepositCompleted' AND message_key = ?",
                                    Long.class,
                                    accountId.toString()))
                    .isEqualTo(1L);
        } finally {
            secondeVie.close();
        }
        arreterJwks();
    }
}
