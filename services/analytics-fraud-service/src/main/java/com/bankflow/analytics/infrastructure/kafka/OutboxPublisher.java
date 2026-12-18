package com.bankflow.analytics.infrastructure.kafka;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Publie les événements de l'outbox sur Kafka (ADR-009). Un lot est lu avec {@code FOR UPDATE SKIP
 * LOCKED}, chaque événement est envoyé en attendant l'accusé de réception, puis marqué publié. Un
 * événement en échec est retenté avec un délai croissant, et le lot s'arrête aussitôt : Kafka est
 * probablement indisponible. Le statut {@code FAILED} est réservé aux erreurs permanentes (contenu
 * illisible, message trop volumineux, sérialisation impossible) ; toute autre erreur reste en
 * {@code PENDING} et est retentée sans fin. Tant qu'un événement attend sa reprise, ou reste en
 * échec définitif ({@code FAILED}), les suivants de la même clé ne partent pas, même d'un lot à
 * l'autre : l'ordre par clé est garanti. Cette garantie suppose une seule instance du service.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final String PRODUCER = "analytics-fraud-service";
    static final String CORRELATION_ID_HEADER = "correlationId";
    static final String MDC_CORRELATION_ID = "correlationId";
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
        return Objects.requireNonNullElse(transactions.execute(status -> publishPending()), 0);
    }

    private record Pending(
            UUID id,
            String eventType,
            int eventVersion,
            String topic,
            String key,
            String payload,
            Instant occurredAt,
            int attempts,
            String correlationId) {}

    private int publishPending() {
        var now = Timestamp.from(clock.instant());
        List<Pending> pending =
                jdbc.query(
                        "SELECT e.id, e.event_type, e.event_version, e.topic, e.message_key,"
                                + " e.payload::text AS payload, e.occurred_at, e.attempts,"
                                + " e.correlation_id"
                                + " FROM outbox_events e"
                                + " WHERE e.status = 'PENDING' AND e.next_attempt_at <= ?"
                                // Un antérieur de même clé, en attente ou FAILED, bloque les
                                // suivants
                                + " AND NOT EXISTS (SELECT 1 FROM outbox_events o"
                                + " WHERE o.topic = e.topic AND o.message_key = e.message_key"
                                + " AND o.created_at < e.created_at"
                                + " AND (o.status = 'FAILED' OR (o.status = 'PENDING'"
                                + " AND o.next_attempt_at > ?)))"
                                + " ORDER BY e.created_at LIMIT ? FOR UPDATE OF e SKIP LOCKED",
                        (rs, row) ->
                                new Pending(
                                        rs.getObject("id", UUID.class),
                                        rs.getString("event_type"),
                                        rs.getInt("event_version"),
                                        rs.getString("topic"),
                                        rs.getString("message_key"),
                                        rs.getString("payload"),
                                        rs.getTimestamp("occurred_at").toInstant(),
                                        rs.getInt("attempts"),
                                        rs.getString("correlation_id")),
                        now,
                        now,
                        batchSize);
        int published = 0;
        for (var event : pending) {
            String json;
            try {
                json = buildEnvelope(event);
            } catch (JacksonException exception) {
                // Erreur permanente : inutile de retenter
                markFailed(event, "contenu illisible", exception);
                continue;
            }
            try {
                var record = new ProducerRecord<>(event.topic(), event.key(), json);
                buildCorrelationHeaders(event).forEach(record.headers()::add);
                kafkaTemplate.send(record).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException exception) {
                // Arrêt du service : la tentative ne compte pas
                Thread.currentThread().interrupt();
                break;
            } catch (Exception exception) {
                // Kafka est probablement indisponible : le reste du lot attend le prochain passage
                recordFailure(event, exception);
                break;
            }
            jdbc.update(
                    "UPDATE outbox_events SET status = 'PUBLISHED', published_at = ?,"
                            + " last_error = NULL WHERE id = ?",
                    Timestamp.from(clock.instant()),
                    event.id());
            published++;
        }
        return published;
    }

    /**
     * En-tête {@code correlationId} du message : la valeur conservée à l'écriture de l'outbox
     * (requête d'origine) si présente, sinon celle du MDC, sinon l'identifiant de l'événement.
     */
    static List<Header> buildCorrelationHeaders(String mdcValue, String storedId, UUID eventId) {
        var value = storedId != null && !storedId.isBlank() ? storedId : mdcValue;
        if (value == null || value.isBlank()) {
            value = eventId.toString();
        }
        return List.of(
                new RecordHeader(CORRELATION_ID_HEADER, value.getBytes(StandardCharsets.UTF_8)));
    }

    private List<Header> buildCorrelationHeaders(Pending event) {
        return buildCorrelationHeaders(
                MDC.get(MDC_CORRELATION_ID), event.correlationId(), event.id());
    }

    private String buildEnvelope(Pending event) {
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("eventId", event.id().toString());
        envelope.put("eventType", event.eventType());
        envelope.put("eventVersion", event.eventVersion());
        envelope.put("occurredAt", event.occurredAt().toString());
        envelope.put("producer", PRODUCER);
        envelope.put("payload", objectMapper.readTree(event.payload()));
        return objectMapper.writeValueAsString(envelope);
    }

    private void markFailed(Pending event, String raison, Exception exception) {
        int attempts = event.attempts() + 1;
        jdbc.update(
                "UPDATE outbox_events SET status = 'FAILED', attempts = ?, last_error = ?"
                        + " WHERE id = ?",
                attempts,
                describeError(exception),
                event.id());
        log.error(
                "Événement {} ({}) en échec définitif : {}", event.id(), event.eventType(), raison);
    }

    private void recordFailure(Pending event, Exception exception) {
        int attempts = event.attempts() + 1;
        if (estErreurPermanente(exception)) {
            markFailed(
                    event,
                    "envoi impossible (message trop volumineux ou non sérialisable)",
                    exception);
            return;
        }
        long delay = (long) Math.min(Math.pow(2, attempts), MAX_BACKOFF_SECONDS);
        jdbc.update(
                "UPDATE outbox_events SET attempts = ?, next_attempt_at = ?, last_error = ?"
                        + " WHERE id = ?",
                attempts,
                Timestamp.from(clock.instant().plusSeconds(delay)),
                describeError(exception),
                event.id());
        if (attempts >= maxAttempts) {
            log.error(
                    "Événement {} ({}) toujours non publié, tentative {} : {}",
                    event.id(),
                    event.eventType(),
                    attempts,
                    describeError(exception));
        } else {
            log.warn(
                    "Événement {} ({}) non publié, tentative {} : {}",
                    event.id(),
                    event.eventType(),
                    attempts,
                    describeError(exception));
        }
    }

    private static boolean estErreurPermanente(Throwable exception) {
        for (var cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof RecordTooLargeException
                    || cause instanceof SerializationException) {
                return true;
            }
        }
        return false;
    }

    private static String describeError(Exception exception) {
        var cause = exception.getCause() != null ? exception.getCause() : exception;
        var errorName = cause.getClass().getName();
        if (errorName.length() > MAX_ERROR_LENGTH) {
            errorName = errorName.substring(0, MAX_ERROR_LENGTH);
        }
        return errorName;
    }
}
