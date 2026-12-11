package com.bankflow.auth.application.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.auth.AuthApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** L'inscription écrit UserRegistered dans l'outbox, dans la même transaction. */
class AuthEventsIntegrationTests extends AuthApiTestSupport {

    @Autowired private JdbcTemplate jdbc;

    @Test
    void lInscriptionEcritUnEvenementUserRegisteredSansDonneeSensible() throws Exception {
        var email = generateUniqueEmail();
        var userId = parseJson(register(email, VALID_PASSWORD)).get("id").asString();

        var row =
                jdbc.queryForMap(
                        "SELECT aggregate_type, event_type, event_version, topic,"
                                + " payload::text AS payload FROM outbox_events"
                                + " WHERE message_key = ?",
                        userId);

        assertThat(row.get("aggregate_type")).isEqualTo("User");
        assertThat(row.get("event_type")).isEqualTo("UserRegistered");
        assertThat(row.get("event_version")).isEqualTo(1);
        assertThat(row.get("topic")).isEqualTo("bank.users");
        assertThat((String) row.get("payload"))
                .contains(email, "ROLE_CLIENT")
                .doesNotContain(VALID_PASSWORD, "password");
    }

    @Test
    void uneInscriptionRefuseeNEcritAucunEvenementSupplementaire() throws Exception {
        var email = generateUniqueEmail();
        var userId = parseJson(register(email, VALID_PASSWORD)).get("id").asString();

        assertThat(register(email, VALID_PASSWORD).statusCode()).isEqualTo(409);

        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outbox_events WHERE message_key = ?",
                                Integer.class,
                                userId))
                .isEqualTo(1);
    }
}
