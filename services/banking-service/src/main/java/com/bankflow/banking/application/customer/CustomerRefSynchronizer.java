package com.bankflow.banking.application.customer;

import com.bankflow.banking.application.event.ProcessedEventRecorder;
import com.bankflow.banking.domain.customer.CustomerRef;
import com.bankflow.banking.domain.customer.CustomerRefRepository;
import com.bankflow.banking.domain.customer.CustomerStatus;
import com.bankflow.banking.domain.customer.event.CustomerRefCreated;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tient la projection locale des clients à jour. Idempotent sur {@code customerId} et insensible au
 * désordre : un événement antérieur à l'état déjà appliqué est ignoré.
 */
@Service
public class CustomerRefSynchronizer {

    private static final Logger log = LoggerFactory.getLogger(CustomerRefSynchronizer.class);
    private static final String CONSUMER_NAME = "banking-service";

    private final CustomerRefRepository customerRefs;

    private final ApplicationEventPublisher events;

    private final ProcessedEventRecorder processedEvents;

    CustomerRefSynchronizer(
            CustomerRefRepository customerRefs,
            ApplicationEventPublisher events,
            ProcessedEventRecorder processedEvents) {
        this.customerRefs = customerRefs;
        this.events = events;
        this.processedEvents = processedEvents;
    }

    /**
     * Un événement déjà traité (même {@code eventId}) est acquitté sans effet ; sinon il est
     * appliqué dans la même transaction que sa marque.
     */
    @Transactional
    public void syncCustomer(
            UUID eventId,
            UUID customerId,
            UUID userId,
            String email,
            CustomerStatus status,
            Boolean demo,
            Instant occurredAt) {
        if (!processedEvents.markProcessed(eventId, CONSUMER_NAME)) {
            log.info("Événement client {} déjà traité", eventId);
            return;
        }
        syncCustomer(customerId, userId, email, status, demo, occurredAt);
    }

    /**
     * Crée la référence si elle manque, sinon la remplace par l'état reçu s'il n'est pas périmé.
     */
    @Transactional
    public void syncCustomer(
            UUID customerId, UUID userId, String email, CustomerStatus status, Instant occurredAt) {
        syncCustomer(customerId, userId, email, status, null, occurredAt);
    }

    /** {@code demo} nul (absent de l'événement) : la valeur déjà connue est conservée. */
    @Transactional
    public void syncCustomer(
            UUID customerId,
            UUID userId,
            String email,
            CustomerStatus status,
            Boolean demo,
            Instant occurredAt) {
        customerRefs
                .findById(customerId)
                .ifPresentOrElse(
                        existing -> {
                            if (existing.isStaleEvent(occurredAt)) {
                                log.debug("Événement client périmé ignoré");
                                return;
                            }
                            existing.applyState(userId, email, status, demo, occurredAt);
                        },
                        () -> {
                            customerRefs.saveAndFlush(
                                    new CustomerRef(
                                            customerId,
                                            userId,
                                            email,
                                            status,
                                            Boolean.TRUE.equals(demo),
                                            occurredAt));
                            events.publishEvent(new CustomerRefCreated(customerId));
                        });
    }
}
