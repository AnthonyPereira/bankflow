package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Quand Kafka est indisponible, l'événement reste dans l'outbox et il est retenté plus tard. */
@TestPropertySource(properties = "bankflow.outbox.poll-delay=1h")
class OutboxPublisherFailureIntegrationTests extends BankingApiTestSupport {

    @MockitoBean private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired private OutboxPublisher publisher;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("indisponible")));
        jdbc.update("DELETE FROM outbox_events");
    }

    private String createAccount() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var account = parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"));
        var accountId = account.get("id").asString();
        deposit(token, accountId);
        // Seul le dépôt reste : AccountCreated, de même clé, passerait avant lui
        jdbc.update("DELETE FROM outbox_events WHERE event_type = 'AccountCreated'");
        return accountId;
    }

    private void deposit(String token, String accountId) throws Exception {
        var response =
                send(
                        "POST",
                        "/accounts/" + accountId + "/deposits",
                        token,
                        "{\"amount\":\"10.00\"}");
        assertThat(response.statusCode()).isEqualTo(201);
    }

    @Test
    void unEchecLaisseLEvenementEnAttenteAvecUneProchaineTentative() throws Exception {
        var accountId = createAccount();

        int published = publisher.publishBatch();

        assertThat(published).isZero();
        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, next_attempt_at, last_error FROM outbox_events"
                                + " WHERE event_type = 'DepositCompleted' AND message_key = ?",
                        accountId);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(((Timestamp) row.get("next_attempt_at")).toInstant()).isAfter(Instant.now());
        assertThat((String) row.get("last_error")).contains("KafkaException");
    }

    @Test
    void laDixiemeTentativeEnEchecTransitoireResteEnPending() throws Exception {
        var accountId = createAccount();
        publisher.publishBatch();
        jdbc.update(
                "UPDATE outbox_events SET attempts = 9, next_attempt_at = now()"
                        + " - interval '1 second'"
                        + " WHERE event_type = 'DepositCompleted' AND message_key = ?",
                accountId);

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, next_attempt_at FROM outbox_events"
                                + " WHERE event_type = 'DepositCompleted' AND message_key = ?",
                        accountId);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(10);
        assertThat(((Timestamp) row.get("next_attempt_at")).toInstant()).isAfter(Instant.now());
    }

    @Test
    void uneRecordTooLargeExceptionPasseLEvenementEnFailed() throws Exception {
        var accountId = createAccount();
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(
                        CompletableFuture.failedFuture(
                                new RecordTooLargeException("message trop volumineux")));

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, last_error FROM outbox_events"
                                + " WHERE event_type = 'DepositCompleted' AND message_key = ?",
                        accountId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat((String) row.get("last_error")).contains("RecordTooLarge");
    }

    @Test
    void unEvenementEnAttenteEstPublieAuRetourDeKafka() throws Exception {
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(
                        CompletableFuture.failedFuture(new KafkaException("indisponible")),
                        CompletableFuture.completedFuture(null));
        var accountId = createAccount();

        assertThat(publisher.publishBatch()).isZero();
        var statusAvant =
                jdbc.queryForObject(
                        "SELECT status FROM outbox_events"
                                + " WHERE event_type = 'DepositCompleted' AND message_key = ?",
                        String.class,
                        accountId);
        assertThat(statusAvant).isEqualTo("PENDING");

        jdbc.update(
                "UPDATE outbox_events SET next_attempt_at = now() - interval '1 second'"
                        + " WHERE message_key = ?",
                accountId);

        assertThat(publisher.publishBatch()).isEqualTo(1);
        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, published_at FROM outbox_events"
                                + " WHERE event_type = 'DepositCompleted' AND message_key = ?",
                        accountId);
        assertThat(row.get("status")).isEqualTo("PUBLISHED");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("published_at")).isNotNull();
    }

    @Test
    void unEvenementDeLaMemeCleNEstPasTenteApresUnEchec() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var accountId =
                parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"))
                        .get("id")
                        .asString();
        deposit(token, accountId);
        deposit(token, accountId);

        publisher.publishBatch();

        // AccountCreated et les deux dépôts partagent la clé : seul le premier est tenté
        var attempts =
                jdbc.queryForList(
                        "SELECT attempts FROM outbox_events WHERE message_key = ?"
                                + " ORDER BY created_at",
                        Integer.class,
                        accountId);
        assertThat(attempts).containsExactly(1, 0, 0);
    }

    @Test
    void unEvenementDeLaMemeCleAttendLaRepriseDuPrecedentAuLotSuivant() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var accountId =
                parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"))
                        .get("id")
                        .asString();
        deposit(token, accountId);
        deposit(token, accountId);
        // AccountCreated est sur bank.accounts, les dépôts sur bank.transactions : le blocage
        // porte sur des événements du même topic et de la même clé
        jdbc.update("DELETE FROM outbox_events WHERE event_type = 'AccountCreated'");

        publisher.publishBatch();
        publisher.publishBatch();

        // L'événement en attente de reprise bloque les suivants, même d'un lot à l'autre
        var rows =
                jdbc.query(
                        "SELECT status, attempts FROM outbox_events WHERE message_key = ?"
                                + " ORDER BY created_at",
                        (rs, rowNum) ->
                                new String[] {
                                    rs.getString("status"), String.valueOf(rs.getInt("attempts"))
                                },
                        accountId);
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> assertThat(row[0]).isEqualTo("PENDING"));
        assertThat(rows).extracting(row -> Integer.parseInt(row[1])).containsExactly(1, 0);

        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        jdbc.update(
                "UPDATE outbox_events SET next_attempt_at = now() - interval '1 second'"
                        + " WHERE message_key = ?",
                accountId);

        assertThat(publisher.publishBatch()).isEqualTo(2);
        var statuts =
                jdbc.queryForList(
                        "SELECT status FROM outbox_events WHERE message_key = ? ORDER BY"
                                + " created_at",
                        String.class,
                        accountId);
        assertThat(statuts).containsOnly("PUBLISHED");
    }

    @Test
    void unEvenementEnEchecDefinitifBloqueLesSuivantsDeLaMemeCle() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var accountId =
                parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"))
                        .get("id")
                        .asString();
        deposit(token, accountId);
        deposit(token, accountId);
        jdbc.update("DELETE FROM outbox_events WHERE event_type = 'AccountCreated'");

        // Premier dépôt en échec définitif, sur le même topic et la même clé que le second
        publisher.publishBatch();
        jdbc.update(
                "UPDATE outbox_events SET status = 'FAILED'"
                        + " WHERE message_key = ? AND event_type = 'DepositCompleted'"
                        + " AND attempts = 1",
                accountId);

        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        assertThat(publisher.publishBatch()).isZero();

        var rows =
                jdbc.query(
                        "SELECT status, attempts FROM outbox_events WHERE message_key = ?"
                                + " AND event_type = 'DepositCompleted' ORDER BY created_at",
                        (rs, rowNum) ->
                                new String[] {
                                    rs.getString("status"), String.valueOf(rs.getInt("attempts"))
                                },
                        accountId);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)[0]).isEqualTo("FAILED");
        assertThat(rows.get(1)[0]).isEqualTo("PENDING");
        assertThat(rows.get(1)[1]).isEqualTo("0");
    }

    @Test
    void leLotSArreteAuPremierEchec() throws Exception {
        var compte1 = createAccount();
        var compte2 = createAccount();
        jdbc.update("DELETE FROM outbox_events WHERE event_type = 'AccountCreated'");

        publisher.publishBatch();

        var attempts =
                jdbc.queryForList(
                        "SELECT attempts FROM outbox_events WHERE event_type = 'DepositCompleted'"
                                + " AND message_key IN (?, ?) ORDER BY created_at",
                        Integer.class,
                        compte1,
                        compte2);
        assertThat(attempts).hasSize(2);
        assertThat(attempts).containsExactlyInAnyOrder(1, 0);
    }
}
