package com.bankflow.auth.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.bankflow.auth.AuthApiTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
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
class OutboxPublisherFailureIntegrationTests extends AuthApiTestSupport {

    @MockitoBean private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired private OutboxPublisher publisher;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("indisponible")));
        jdbc.update("DELETE FROM outbox_events");
    }

    private String registerUser() throws Exception {
        var userId =
                parseJson(register(generateUniqueEmail(), VALID_PASSWORD)).get("id").asString();
        // Le lot s'arrête au premier échec : les lignes du rejeu au démarrage, plus anciennes,
        // passeraient avant celle du test
        jdbc.update("DELETE FROM outbox_events WHERE message_key <> ?", userId);
        return userId;
    }

    @Test
    void unEchecLaisseLEvenementEnAttenteAvecUneProchaineTentative() throws Exception {
        var userId = registerUser();

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, next_attempt_at, last_error FROM outbox_events"
                                + " WHERE message_key = ?",
                        userId);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(((Timestamp) row.get("next_attempt_at")).toInstant()).isAfter(Instant.now());
        assertThat((String) row.get("last_error")).contains("KafkaException");
    }

    @Test
    void laDixiemeTentativeEnEchecTransitoireResteEnPending() throws Exception {
        var userId = registerUser();
        publisher.publishBatch();
        jdbc.update(
                "UPDATE outbox_events SET attempts = 9, next_attempt_at = now() - interval '1"
                        + " minute' WHERE message_key = ?",
                userId);

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, next_attempt_at FROM outbox_events"
                                + " WHERE message_key = ?",
                        userId);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(10);
    }

    @Test
    void uneRecordTooLargeExceptionPasseLEvenementEnFailed() throws Exception {
        var userId = registerUser();
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(
                        CompletableFuture.failedFuture(
                                new RecordTooLargeException("message trop volumineux")));

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, last_error FROM outbox_events"
                                + " WHERE message_key = ?",
                        userId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat((String) row.get("last_error")).contains("RecordTooLarge");
    }

    @Test
    void unEvenementDeLaMemeCleNEstPasTenteApresUnEchec() throws Exception {
        var userId = registerUser();
        // Un second événement de même clé, comme le ferait un rejeu
        jdbc.update(
                "INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type,"
                        + " event_version, topic, message_key, payload, status, next_attempt_at,"
                        + " occurred_at, created_at)"
                        + " SELECT gen_random_uuid(), aggregate_type, aggregate_id, event_type,"
                        + " event_version, topic, message_key, payload, status, next_attempt_at,"
                        + " occurred_at, created_at + interval '1 second'"
                        + " FROM outbox_events WHERE message_key = ?",
                userId);

        publisher.publishBatch();

        var attempts =
                jdbc.queryForList(
                        "SELECT attempts FROM outbox_events WHERE message_key = ?"
                                + " ORDER BY created_at",
                        Integer.class,
                        userId);
        assertThat(attempts).containsExactly(1, 0);
    }
}
