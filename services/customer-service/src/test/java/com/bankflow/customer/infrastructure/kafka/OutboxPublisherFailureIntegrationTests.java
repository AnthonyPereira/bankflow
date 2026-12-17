package com.bankflow.customer.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.bankflow.customer.CustomerApiTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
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
class OutboxPublisherFailureIntegrationTests extends CustomerApiTestSupport {

    @MockitoBean private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired private OutboxPublisher publisher;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("indisponible")));
        jdbc.update("DELETE FROM outbox_events");
    }

    @Test
    void unEchecLaisseLEvenementEnAttenteAvecUneProchaineTentative() {
        var customer = createCustomer(generateUniqueEmail(), false);

        int published = publisher.publishBatch();

        assertThat(published).isZero();
        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, next_attempt_at, last_error FROM outbox_events"
                                + " WHERE event_type = 'CustomerCreated' AND message_key = ?",
                        customer.getId().toString());
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(((Timestamp) row.get("next_attempt_at")).toInstant()).isAfter(Instant.now());
        assertThat((String) row.get("last_error")).contains("KafkaException");
    }

    @Test
    void laDixiemeTentativeEnEchecTransitoireResteEnPending() {
        var customer = createCustomer(generateUniqueEmail(), false);
        publisher.publishBatch();
        jdbc.update(
                "UPDATE outbox_events SET attempts = 9, next_attempt_at = now() - interval '1"
                        + " minute' WHERE message_key = ?",
                customer.getId().toString());

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, next_attempt_at FROM outbox_events"
                                + " WHERE event_type = 'CustomerCreated' AND message_key = ?",
                        customer.getId().toString());
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(10);
    }

    @Test
    void uneRecordTooLargeExceptionPasseLEvenementEnFailed() {
        var customer = createCustomer(generateUniqueEmail(), false);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(
                        CompletableFuture.failedFuture(
                                new RecordTooLargeException("message trop volumineux")));

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, last_error FROM outbox_events"
                                + " WHERE event_type = 'CustomerCreated' AND message_key = ?",
                        customer.getId().toString());
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat((String) row.get("last_error")).contains("RecordTooLarge");
    }

    @Test
    void unEvenementDeLaMemeCleNEstPasTenteApresUnEchec() {
        var customer = createCustomer(generateUniqueEmail(), false);
        registrationService.registerUser(
                UUID.randomUUID(), customer.getUserId(), customer.getEmail(), false);

        publisher.publishBatch();

        // Les deux CustomerCreated partagent la clé : seul le premier est tenté
        var attempts =
                jdbc.queryForList(
                        "SELECT attempts FROM outbox_events WHERE event_type = 'CustomerCreated'"
                                + " AND message_key = ?"
                                + " ORDER BY created_at",
                        Integer.class,
                        customer.getId().toString());
        assertThat(attempts).containsExactly(1, 0);
    }
}
