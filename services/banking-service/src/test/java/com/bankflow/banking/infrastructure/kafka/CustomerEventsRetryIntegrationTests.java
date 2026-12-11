package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.application.customer.CustomerRefSynchronizer;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Une erreur temporaire de la base est retentée, puis le message est traité. */
class CustomerEventsRetryIntegrationTests extends BankingApiTestSupport {

    private static final String TOPIC = "bank.customers";
    private static final Instant T1 = Instant.parse("2026-11-23T10:00:00Z");

    @Autowired private KafkaTemplate<String, String> kafka;
    @Autowired private JdbcTemplate jdbc;

    @MockitoSpyBean private CustomerRefSynchronizer synchronizer;

    @Test
    void uneErreurTemporaireEstRetenteePuisLeMessageEstTraite() throws Exception {
        var customerId = UUID.randomUUID();
        var failures = new AtomicInteger();
        doAnswer(
                        invocation -> {
                            if (customerId.equals(invocation.getArgument(1))
                                    && failures.getAndIncrement() == 0) {
                                throw new TransientDataAccessResourceException("base indisponible");
                            }
                            return invocation.callRealMethod();
                        })
                .when(synchronizer)
                .syncCustomer(any(), any(), any(), any(), any(), any(), any());

        publish(
                customerId,
                "CustomerCreated",
                1,
                UUID.randomUUID(),
                "retry@bankflow.test",
                "ACTIVE",
                T1);

        awaitTrue(() -> countRefs(customerId) == 1);
        assertThat(failures.get()).isEqualTo(2); // 1 échec + 1 réussite
    }

    private void publish(
            UUID customerId,
            String eventType,
            int version,
            UUID userId,
            String email,
            String status,
            Instant occurredAt)
            throws Exception {
        var envelope =
                """
                {"eventId":"%s","eventType":"%s","eventVersion":%d,"occurredAt":"%s",\
                "producer":"customer-service","payload":{"customerId":"%s","userId":"%s",\
                "email":"%s","status":"%s"}}\
                """
                        .formatted(
                                UUID.randomUUID(),
                                eventType,
                                version,
                                occurredAt,
                                customerId,
                                userId,
                                email,
                                status);
        kafka.send(TOPIC, "tests", envelope).get();
    }

    private int countRefs(UUID customerId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM customer_refs WHERE customer_id = ?::uuid",
                Integer.class,
                customerId.toString());
    }

    /** Attente bornée : la consommation est asynchrone. */
    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Condition non remplie dans le délai imparti");
    }
}
