package com.bankflow.banking.application.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.BankingApiTestSupport;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** La purge ne supprime que les événements publiés depuis plus de 7 jours. */
class OutboxPurgerIntegrationTests extends BankingApiTestSupport {

    @Autowired private OutboxPurger purger;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM outbox_events");
    }

    @Test
    void laPurgeSupprimeLesEvenementsPubliesExpiresEtGardeLesAutres() {
        var old = insert("PUBLISHED", OffsetDateTime.now().minusDays(8));
        var recent = insert("PUBLISHED", OffsetDateTime.now().minusDays(1));
        var pending = insert("PENDING", null);
        jdbc.update(
                "UPDATE outbox_events SET created_at = now() - interval '9 days' WHERE id = ?",
                pending);

        int deleted = purger.purgeExpired();

        assertThat(deleted).isEqualTo(1);
        List<UUID> remaining = jdbc.queryForList("SELECT id FROM outbox_events", UUID.class);
        assertThat(remaining).containsExactlyInAnyOrder(recent, pending).doesNotContain(old);
    }

    private UUID insert(String status, OffsetDateTime publishedAt) {
        var id = UUID.randomUUID();
        var now = OffsetDateTime.now();
        jdbc.update(
                "INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type,"
                        + " event_version, topic, message_key, payload, status, next_attempt_at,"
                        + " occurred_at, created_at, published_at)"
                        + " VALUES (?, 'ACCOUNT', ?, 'AccountCreated', 1, 'bank.accounts', 'k',"
                        + " '{}'::jsonb, ?, ?, ?, ?, ?)",
                id,
                UUID.randomUUID(),
                status,
                now,
                now,
                now,
                publishedAt);
        return id;
    }
}
