package com.bankflow.analytics.application.outbox;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Écrit un événement dans l'outbox. L'écriture rejoint toujours la transaction métier : si elle est
 * annulée, l'événement l'est aussi (ADR-009). Le correlationId de la requête d'origine, lu dans le
 * MDC, est conservé dans l'événement pour suivre la chaîne complète via Kafka (BF-020-08).
 */
@Service
public class OutboxWriter {

    private static final int EVENT_VERSION = 1;
    static final String MDC_CORRELATION_ID = "correlationId";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    OutboxWriter(JdbcTemplate jdbc, ObjectMapper objectMapper, Clock clock) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(
            String aggregateType,
            UUID aggregateId,
            String eventType,
            String topic,
            String messageKey,
            Map<String, Object> payload,
            Instant occurredAt) {
        var occurred = Timestamp.from(occurredAt);
        jdbc.update(
                "INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type,"
                    + " event_version, topic, message_key, payload, status, attempts,"
                    + " next_attempt_at, occurred_at, created_at, correlation_id) VALUES (?, ?, ?,"
                    + " ?, ?, ?, ?, CAST(? AS jsonb), 'PENDING', 0, ?, ?, ?, ?)",
                UUID.randomUUID(),
                aggregateType,
                aggregateId,
                eventType,
                EVENT_VERSION,
                topic,
                messageKey,
                objectMapper.writeValueAsString(payload),
                occurred,
                occurred,
                Timestamp.from(clock.instant()),
                MDC.get(MDC_CORRELATION_ID));
    }
}
