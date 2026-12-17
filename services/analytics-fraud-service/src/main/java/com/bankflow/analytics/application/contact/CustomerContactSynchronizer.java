package com.bankflow.analytics.application.contact;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tient {@code customer_contacts} à jour : la correspondance entre un client et l'utilisateur qui
 * porte son JWT. Un événement plus ancien que l'état connu est ignoré.
 */
@Service
public class CustomerContactSynchronizer {

    private static final String UPSERT =
            """
            INSERT INTO customer_contacts (customer_id, user_id, updated_at)
            VALUES (?, ?, ?)
            ON CONFLICT (customer_id) DO UPDATE SET
                user_id = EXCLUDED.user_id,
                updated_at = EXCLUDED.updated_at
            WHERE customer_contacts.updated_at < EXCLUDED.updated_at
            """;

    /** Complète une ligne antérieure sans userId, même si l'événement est plus ancien. */
    private static final String COMPLETE_USER_ID =
            """
            UPDATE customer_contacts SET user_id = ?
            WHERE customer_id = ? AND user_id IS NULL
            """;

    /** Mémorise si le client est un client de démonstration. */
    public void markDemo(UUID customerId, boolean demo) {
        jdbc.update(
                "UPDATE customer_contacts SET demo = ? WHERE customer_id = ?", demo, customerId);
    }

    private final JdbcTemplate jdbc;

    CustomerContactSynchronizer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Crée ou met à jour la copie locale de la correspondance d'un client. */
    @Transactional
    public void syncContact(UUID customerId, UUID userId, Instant occurredAt) {
        var date = Timestamp.from(occurredAt.truncatedTo(ChronoUnit.MICROS));
        jdbc.update(UPSERT, customerId, userId, date);
        jdbc.update(COMPLETE_USER_ID, userId, customerId);
    }
}
