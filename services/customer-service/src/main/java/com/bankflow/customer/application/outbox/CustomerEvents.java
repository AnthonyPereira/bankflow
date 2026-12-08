package com.bankflow.customer.application.outbox;

import com.bankflow.customer.domain.customer.CustomerStatus;
import com.bankflow.customer.domain.customer.event.CustomerCreated;
import com.bankflow.customer.domain.customer.event.CustomerUpdated;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Écrit {@code CustomerCreated} et {@code CustomerUpdated} dans l'outbox, dans la transaction qui a
 * publié l'événement applicatif (ADR-009). Les coordonnées personnelles ne quittent jamais le
 * service.
 */
@Service
public class CustomerEvents {

    public static final String TOPIC = "bank.customers";

    private static final String AGGREGATE_TYPE = "Customer";

    private final OutboxWriter outbox;

    CustomerEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    @EventListener
    void onCustomerCreated(CustomerCreated event) {
        append(
                "CustomerCreated",
                event.customerId(),
                event.userId(),
                event.email(),
                event.status(),
                event.demo(),
                event.occurredAt());
    }

    @EventListener
    void onCustomerUpdated(CustomerUpdated event) {
        append(
                "CustomerUpdated",
                event.customerId(),
                event.userId(),
                event.email(),
                event.status(),
                event.demo(),
                event.occurredAt());
    }

    private void append(
            String eventType,
            UUID customerId,
            UUID userId,
            String email,
            CustomerStatus status,
            boolean demo,
            Instant occurredAt) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("customerId", customerId.toString());
        payload.put("userId", userId.toString());
        payload.put("email", email);
        payload.put("status", status.name());
        payload.put("demo", demo);
        outbox.append(
                AGGREGATE_TYPE,
                customerId,
                eventType,
                TOPIC,
                customerId.toString(),
                payload,
                occurredAt);
    }
}
