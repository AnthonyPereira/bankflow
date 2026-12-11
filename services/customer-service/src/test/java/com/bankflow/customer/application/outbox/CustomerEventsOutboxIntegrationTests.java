package com.bankflow.customer.application.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.bankflow.customer.CustomerApiTestSupport;
import com.bankflow.customer.application.customer.CustomerAdminService;
import com.bankflow.customer.domain.customer.CustomerStatus;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Les changements de client écrivent leurs événements dans l'outbox, puis ils sont publiés. */
class CustomerEventsOutboxIntegrationTests extends CustomerApiTestSupport {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private CustomerAdminService adminService;

    private int countEvents(String customerId, String eventType) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE message_key = ? AND event_type = ?",
                Integer.class,
                customerId,
                eventType);
    }

    @Test
    void creerUnClientEcritCustomerCreatedDansLOutboxEtLePublieAvecLIdDeLaLigne() {
        var customer = createCustomer(generateUniqueEmail(), false);
        var key = customer.getId().toString();

        assertThat(countEvents(key, "CustomerCreated")).isEqualTo(1);
        var message = awaitEvents("bank.customers", key, "CustomerCreated", 1).getFirst();
        var eventId = message.get("eventId").asString();
        assertThat(message.get("producer").asString()).isEqualTo("customer-service");
        assertThat(message.get("payload").get("userId").asString())
                .isEqualTo(customer.getUserId().toString());
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() ->
                        assertThat(
                                        jdbc.queryForObject(
                                                "SELECT status FROM outbox_events"
                                                        + " WHERE id = ?::uuid",
                                                String.class,
                                                eventId))
                                .isEqualTo("PUBLISHED"));
    }

    @Test
    void changerLeStatutEcritCustomerUpdatedDansLOutbox() {
        var customer = createCustomer(generateUniqueEmail(), false);

        adminService.changeStatus(customer.getId(), CustomerStatus.SUSPENDED, false);

        assertThat(countEvents(customer.getId().toString(), "CustomerUpdated")).isEqualTo(1);
    }
}
