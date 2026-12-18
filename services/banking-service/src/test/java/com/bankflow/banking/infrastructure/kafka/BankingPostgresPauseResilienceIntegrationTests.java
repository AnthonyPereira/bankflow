package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.ResilienceTestSupport;
import java.math.BigDecimal;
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
 * Résilience bancaire (BF-019-05) : PostgreSQL est suspendu par Docker. L'API répond une erreur
 * propre (Problem Details, pas de trace de pile), et à la reprise tout refonctionne sans donnée
 * corrompue. Conteneurs propres à cette classe, jamais ceux partagés.
 */
@Tag("resilience")
@Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@Testcontainers
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.hikari.connection-timeout=5000",
            "spring.datasource.hikari.data-source-properties.socketTimeout=5"
        })
@ActiveProfiles("test")
class BankingPostgresPauseResilienceIntegrationTests extends ResilienceTestSupport {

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

    private record Client(UUID userId, UUID accountId) {}

    /** Crée un client actif et son compte ouvert via l'API. */
    private Client ouvrirCompte() throws Exception {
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
        var accountId = UUID.fromString(json().readTree(reponse.body()).get("id").asString());
        return new Client(userId, accountId);
    }

    private BigDecimal solde(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT balance FROM accounts WHERE id = ?::uuid",
                BigDecimal.class,
                accountId.toString());
    }

    @Test
    void laBaseSuspendueRepondUneErreurProprePuisToutRefonctionneALaReprise() throws Exception {
        var client = ouvrirCompte();
        var jeton = jeton(client.userId());

        suspendreConteneur(POSTGRES.getContainerId());
        try {
            var reponse =
                    envoyer(
                            "GET",
                            "/accounts/" + client.accountId() + "/balance",
                            jeton,
                            null,
                            Map.of(),
                            port);

            assertThat(reponse.statusCode()).isEqualTo(500);
            assertThat(reponse.headers().firstValue("Content-Type").orElseThrow())
                    .contains("application/problem+json");
            // Erreur propre : pas de trace de pile dans la réponse
            assertThat(reponse.body()).doesNotContain("Exception").doesNotContain("java.");
        } finally {
            relancerConteneur(POSTGRES.getContainerId());
        }

        // La base est de retour : un dépôt passe, l'événement part et le ledger reste cohérent
        var depot =
                envoyer(
                        "POST",
                        "/accounts/" + client.accountId() + "/deposits",
                        jeton,
                        "{\"amount\":\"80.00\"}",
                        Map.of(),
                        port);
        assertThat(depot.statusCode()).isEqualTo(201);
        var echeance = System.nanoTime() + 60_000_000_000L;
        while (System.nanoTime() < echeance && !estPublie(client.accountId())) {
            Thread.sleep(200);
        }
        assertThat(estPublie(client.accountId())).isTrue();
        assertThat(solde(client.accountId())).isEqualByComparingTo("80.00");
        // Aucune donnée corrompue : les écritures du ledger s'équilibrent sur toute la base
        var ecart =
                jdbc.queryForObject(
                        "SELECT COALESCE(SUM(CASE direction WHEN 'CREDIT' THEN amount ELSE"
                                + " -amount END), 0) FROM ledger_entries",
                        BigDecimal.class);
        assertThat(ecart).isEqualByComparingTo("0");
    }

    private boolean estPublie(UUID accountId) {
        var statuts =
                jdbc.queryForList(
                        "SELECT status FROM outbox_events WHERE event_type = 'DepositCompleted'"
                                + " AND message_key = ?",
                        String.class,
                        accountId.toString());
        return !statuts.isEmpty() && "PUBLISHED".equals(statuts.getFirst());
    }
}
