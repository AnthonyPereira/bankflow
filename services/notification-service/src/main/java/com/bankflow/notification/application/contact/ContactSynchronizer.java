package com.bankflow.notification.application.contact;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tient {@code customer_contacts} à jour. Un événement plus ancien que l'état connu est ignoré ; un
 * {@code demo} absent garde la valeur connue.
 */
@Service
public class ContactSynchronizer {

    private static final String UPSERT =
            """
            INSERT INTO customer_contacts (customer_id, user_id, email, demo, updated_at)
            VALUES (?, ?, ?, COALESCE(?, FALSE), ?)
            ON CONFLICT (customer_id) DO UPDATE SET
                user_id = EXCLUDED.user_id,
                email = EXCLUDED.email,
                demo = COALESCE(?, customer_contacts.demo),
                updated_at = EXCLUDED.updated_at
            WHERE customer_contacts.updated_at < EXCLUDED.updated_at
            """;

    /** Complète une ligne antérieure sans userId, même si l'événement est plus ancien. */
    private static final String COMPLETE_USER_ID =
            """
            UPDATE customer_contacts SET user_id = ?
            WHERE customer_id = ? AND user_id IS NULL
            """;

    private final JdbcTemplate jdbc;

    ContactSynchronizer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Crée ou met à jour la copie locale du contact d'un client. */
    @Transactional
    public void syncContact(
            UUID customerId, UUID userId, String email, Boolean demo, Instant occurredAt) {
        var date = Timestamp.from(occurredAt.truncatedTo(ChronoUnit.MICROS));
        jdbc.update(UPSERT, customerId, userId, email, demo, date, demo);
        jdbc.update(COMPLETE_USER_ID, userId, customerId);
    }
}
