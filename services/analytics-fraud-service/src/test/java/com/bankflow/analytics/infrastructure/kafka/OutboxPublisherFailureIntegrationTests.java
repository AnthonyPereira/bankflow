package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.bankflow.analytics.AnalyticsApiTestSupport;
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
class OutboxPublisherFailureIntegrationTests extends AnalyticsApiTestSupport {

    @MockitoBean private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired private OutboxPublisher publisher;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("indisponible")));
        jdbc.update("DELETE FROM outbox_events");
    }

    private UUID createEvent() {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type,"
                        + " event_version, topic, message_key, payload, status, attempts,"
                        + " next_attempt_at, occurred_at, created_at)"
                        + " VALUES (?, 'Test', ?, 'TestEvent', 1, 'bank.analytics', ?,"
                        + " CAST('{}' AS jsonb), 'PENDING', 0, now() - interval '1 second',"
                        + " now() - interval '1 second', now() - interval '1 second')",
                id,
                UUID.randomUUID(),
                UUID.randomUUID().toString());
        return id;
    }

    @Test
    void laDixiemeTentativeEnEchecTransitoireResteEnPending() {
        var id = createEvent();
        publisher.publishBatch();
        jdbc.update(
                "UPDATE outbox_events SET attempts = 9, next_attempt_at = now()"
                        + " - interval '1 second' WHERE id = ?",
                id);

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, next_attempt_at FROM outbox_events WHERE id = ?",
                        id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(10);
    }

    @Test
    void uneRecordTooLargeExceptionPasseLEvenementEnFailed() {
        var id = createEvent();
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(
                        CompletableFuture.failedFuture(
                                new RecordTooLargeException("message trop volumineux")));

        publisher.publishBatch();

        var row =
                jdbc.queryForMap(
                        "SELECT status, attempts, last_error FROM outbox_events WHERE id = ?", id);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat((String) row.get("last_error")).contains("RecordTooLarge");
    }
}
