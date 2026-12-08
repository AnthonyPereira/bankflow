package com.bankflow.customer.application.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.customer.CustomerApiTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class ProcessedEventRecorderIntegrationTests extends CustomerApiTestSupport {

    @Autowired private ProcessedEventRecorder recorder;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void lAnciennetePurgeLesLignesDePlusDeTrenteJoursEtGardeLesRecentes() {
        var old = UUID.randomUUID();
        var recent = UUID.randomUUID();
        insert(old, Instant.now().minus(31, ChronoUnit.DAYS));
        insert(recent, Instant.now().minus(29, ChronoUnit.DAYS));

        var deleted = recorder.purgeExpired();

        assertThat(deleted).isGreaterThanOrEqualTo(1);
        assertThat(exists(old)).isFalse();
        assertThat(exists(recent)).isTrue();
    }

    private void insert(UUID eventId, Instant processedAt) {
        jdbcTemplate.update(
                "INSERT INTO processed_events (event_id, consumer_name, processed_at)"
                        + " VALUES (?, 'test', ?)",
                eventId,
                Timestamp.from(processedAt));
    }

    private boolean exists(UUID eventId) {
        return jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM processed_events WHERE event_id = ?",
                        Integer.class,
                        eventId)
                == 1;
    }
}
