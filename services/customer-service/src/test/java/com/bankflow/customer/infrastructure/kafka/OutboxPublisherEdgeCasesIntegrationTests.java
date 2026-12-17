package com.bankflow.customer.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bankflow.customer.CustomerApiTestSupport;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Cas limites de l'OutboxPublisher : contenu illisible et arrêt du service pendant un envoi. */
@TestPropertySource(properties = "bankflow.outbox.poll-delay=1h")
class OutboxPublisherEdgeCasesIntegrationTests extends CustomerApiTestSupport {

    @MockitoBean private KafkaTemplate<String, String> kafkaTemplate;

    @MockitoSpyBean private ObjectMapper objectMapper;

    @Autowired private PlatformTransactionManager transactionManager;
    private OutboxPublisher publisher;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM outbox_events");
        // Les contextes de test en cache ont leur propre publisher sur la même base : les lignes
        // de test ne sont dues que dans une heure, et seul ce publisher a une horloge en avance.
        publisher =
                new OutboxPublisher(
                        jdbc,
                        transactionManager,
                        kafkaTemplate,
                        objectMapper,
                        Clock.offset(Clock.systemUTC(), Duration.ofHours(1)),
                        100,
                        10,
                        Duration.ofSeconds(5));
    }

    private UUID insertPendingEvent() {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type,"
                        + " event_version, topic, message_key, payload, status, attempts,"
                        + " next_attempt_at, occurred_at, created_at)"
                        + " VALUES (?, 'Test', ?, 'TestEvent', 1, 'bank.customers', ?,"
                        + " CAST(? AS jsonb), 'PENDING', 0, now() + interval '30 minutes',"
                        + " now() - interval '1 second', now() - interval '1 second')",
                id,
                UUID.randomUUID(),
                UUID.randomUUID().toString(),
                "{\"a\":1}");
        return id;
    }

    private String status(UUID id) {
        return jdbc.queryForObject(
                "SELECT status FROM outbox_events WHERE id = ?", String.class, id);
    }

    private int attempts(UUID id) {
        return jdbc.queryForObject(
                "SELECT attempts FROM outbox_events WHERE id = ?", Integer.class, id);
    }

    @Test
    void unContenuIllisiblePasseAussitotEnFailedSansEnvoi() {
        var id = insertPendingEvent();
        doThrow(mock(JacksonException.class)).when(objectMapper).readTree(anyString());

        publisher.publishBatch();

        assertThat(status(id)).isEqualTo("FAILED");
        assertThat(attempts(id)).isEqualTo(1);
        verify(kafkaTemplate, never()).send(any(ProducerRecord.class));
    }

    @Test
    void uneInterruptionNeCompteePasLaTentative() throws Exception {
        var id = insertPendingEvent();
        @SuppressWarnings("unchecked")
        CompletableFuture<SendResult<String, String>> future = mock(CompletableFuture.class);
        when(future.get(anyLong(), any(TimeUnit.class)))
                .thenThrow(new InterruptedException("arrêt"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(future);

        publisher.publishBatch();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(status(id)).isEqualTo("PENDING");
        assertThat(attempts(id)).isZero();
    }
}
