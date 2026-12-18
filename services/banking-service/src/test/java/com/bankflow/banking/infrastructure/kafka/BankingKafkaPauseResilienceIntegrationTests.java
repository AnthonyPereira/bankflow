package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.ResilienceTestSupport;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Résilience bancaire (BF-019-01 et 07) : le broker Kafka est suspendu par Docker. Un dépôt réussit
 * quand même, l'outbox accumule l'événement, et à la reprise du broker l'événement est publié et
 * marqué PUBLISHED. Conteneurs propres à cette classe, jamais ceux partagés.
 */
@Tag("resilience")
@Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class BankingKafkaPauseResilienceIntegrationTests extends ResilienceTestSupport {

    @Container @ServiceConnection
    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka-native:4.4.0"));

    @Container @ServiceConnection
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

    private static String urlJwks;

    @Value("${local.server.port}")
    private int port;

    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void proprietesJwks(DynamicPropertyRegistry registry) {
        urlJwks = demarrerJwks();
        registry.add("JWK_SET_URI", () -> urlJwks);
    }

    @AfterAll
    static void apresTout() {
        arreterJwks();
    }

    /** Crée un client actif et son compte ouvert via l'API ; renvoie l'identifiant du compte. */
    private UUID ouvrirCompte() throws Exception {
        var userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO customer_refs (customer_id, user_id, email, status, updated_at)"
                        + " VALUES (?, ?, ?, 'ACTIVE', now())",
                UUID.randomUUID(),
                userId,
                userId + "@bankflow.test");
        var reponse =
                envoyer(
                        "POST",
                        "/accounts",
                        jeton(userId),
                        "{\"currency\":\"EUR\"}",
                        Map.of(),
                        port);
        assertThat(reponse.statusCode()).isEqualTo(201);
        return UUID.fromString(json().readTree(reponse.body()).get("id").asString());
    }

    /** Le user_id du client propriétaire du compte, pour signer un jeton. */
    private UUID proprietaireDuCompte(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT c.user_id FROM customer_refs c JOIN accounts a"
                        + " ON a.customer_id = c.customer_id WHERE a.id = ?::uuid",
                UUID.class,
                accountId.toString());
    }

    private String statutEvenement(UUID idEvenement) {
        var statuts =
                jdbc.queryForList(
                        "SELECT status FROM outbox_events WHERE id = ?::uuid",
                        String.class,
                        idEvenement.toString());
        return statuts.isEmpty() ? null : statuts.getFirst();
    }

    private UUID idEvenementDepot(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT id FROM outbox_events WHERE event_type = 'DepositCompleted'"
                        + " AND message_key = ?",
                UUID.class,
                accountId.toString());
    }

    private void attendrePublication(UUID idEvenement) throws InterruptedException {
        var echeance = System.nanoTime() + 60_000_000_000L;
        while (System.nanoTime() < echeance && !"PUBLISHED".equals(statutEvenement(idEvenement))) {
            Thread.sleep(200);
        }
    }

    @Test
    void unDepotReussitPendantLaPanneDeKafkaPuisLEvenementPartALaReprise() throws Exception {
        var accountId = ouvrirCompte();
        var jeton = jeton(proprietaireDuCompte(accountId));

        suspendreConteneur(KAFKA.getContainerId());
        UUID idEvenement;
        try {
            var depot =
                    envoyer(
                            "POST",
                            "/accounts/" + accountId + "/deposits",
                            jeton,
                            "{\"amount\":\"150.00\"}",
                            Map.of(),
                            port);

            assertThat(depot.statusCode()).isEqualTo(201);
            idEvenement = idEvenementDepot(accountId);
            // L'événement s'accumule dans l'outbox, le broker ne pouvant pas l'accepter
            assertThat(statutEvenement(idEvenement)).isEqualTo("PENDING");
        } finally {
            relancerConteneur(KAFKA.getContainerId());
        }

        // Le broker est de retour : l'outbox publie l'événement accumulé
        attendrePublication(idEvenement);
        assertThat(statutEvenement(idEvenement)).isEqualTo("PUBLISHED");
    }
}
