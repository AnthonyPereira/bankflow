package com.bankflow.banking.infrastructure.kafka;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Publie les événements de l'outbox sur Kafka (ADR-009). Un lot est lu avec {@code FOR UPDATE SKIP
 * LOCKED}, chaque événement est envoyé en attendant l'accusé de réception, puis marqué publié. Un
 * événement en échec est retenté avec un délai croissant ; les suivants de la même clé attendent,
 * pour garder l'ordre par compte.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final String PRODUCER = "banking-service";
    private static final long MAX_BACKOFF_SECONDS = 300;
    private static final int MAX_ERROR_LENGTH = 500;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final int batchSize;
    private final int maxAttempts;
    private final Duration sendTimeout;

    OutboxPublisher(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${bankflow.outbox.batch-size}") int batchSize,
            @Value("${bankflow.outbox.max-attempts}") int maxAttempts,
            @Value("${bankflow.outbox.send-timeout}") Duration sendTimeout) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.sendTimeout = sendTimeout;
    }

    @Scheduled(fixedDelayString = "${bankflow.outbox.poll-delay}")
    void publishScheduled() {
        publishBatch();
    }

    /** Publie un lot d'événements et renvoie le nombre d'événements publiés. */
    public int publishBatch() {
        var published = transactions.execute(status -> publishPending());
        return published == null ? 0 : published;
    }

    private record Pending(
            UUID id,
            String eventType,
            int eventVersion,
            String topic,
            String key,
            String payload,
            Instant occurredAt,
            int attempts) {}

    private int publishPending() {
        List<Pending> pending =
                jdbc.query(
                        "SELECT id, event_type, event_version, topic, message_key,"
                                + " payload::text AS payload, occurred_at, attempts"
                                + " FROM outbox_events"
                                + " WHERE status = 'PENDING' AND next_attempt_at <= ?"
                                + " ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED",
                        (rs, row) ->
                                new Pending(
                                        rs.getObject("id", UUID.class),
                                        rs.getString("event_type"),
                                        rs.getInt("event_version"),
                                        rs.getString("topic"),
                                        rs.getString("message_key"),
                                        rs.getString("payload"),
                                        rs.getTimestamp("occurred_at").toInstant(),
                                        rs.getInt("attempts")),
                        Timestamp.from(clock.instant()),
                        batchSize);
        var failedKeys = new HashSet<String>();
        int published = 0;
        for (var event : pending) {
            if (failedKeys.contains(event.key())) {
                continue;
            }
            try {
                send(event);
                jdbc.update(
                        "UPDATE outbox_events SET status = 'PUBLISHED', published_at = ?,"
                                + " last_error = NULL WHERE id = ?",
                        Timestamp.from(clock.instant()),
                        event.id());
                published++;
            } catch (Exception exception) {
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                failedKeys.add(event.key());
                recordFailure(event, exception);
            }
        }
        return published;
    }

    private void send(Pending event) throws Exception {
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("eventId", event.id().toString());
        envelope.put("eventType", event.eventType());
        envelope.put("eventVersion", event.eventVersion());
        envelope.put("occurredAt", event.occurredAt().toString());
        envelope.put("producer", PRODUCER);
        envelope.put("payload", objectMapper.readTree(event.payload()));
        var json = objectMapper.writeValueAsString(envelope);
        kafkaTemplate
                .send(event.topic(), event.key(), json)
                .get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void recordFailure(Pending event, Exception exception) {
        var cause = exception.getCause() != null ? exception.getCause() : exception;
        var errorName = cause.getClass().getName();
        if (errorName.length() > MAX_ERROR_LENGTH) {
            errorName = errorName.substring(0, MAX_ERROR_LENGTH);
        }
        int attempts = event.attempts() + 1;
        if (attempts >= maxAttempts) {
            jdbc.update(
                    "UPDATE outbox_events SET status = 'FAILED', attempts = ?, last_error = ?"
                            + " WHERE id = ?",
                    attempts,
                    errorName,
                    event.id());
            log.error(
                    "Événement {} ({}) en échec définitif après {} tentatives",
                    event.id(),
                    event.eventType(),
                    attempts);
            return;
        }
        long delay = (long) Math.min(Math.pow(2, attempts), MAX_BACKOFF_SECONDS);
        jdbc.update(
                "UPDATE outbox_events SET attempts = ?, next_attempt_at = ?, last_error = ?"
                        + " WHERE id = ?",
                attempts,
                Timestamp.from(clock.instant().plusSeconds(delay)),
                errorName,
                event.id());
        log.warn(
                "Événement {} ({}) non publié, tentative {} : {}",
                event.id(),
                event.eventType(),
                attempts,
                cause.getClass().getSimpleName());
    }
}
