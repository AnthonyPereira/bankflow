package com.bankflow.customer.application.onboarding;

import com.bankflow.customer.application.outbox.OutboxWriter;
import com.bankflow.customer.domain.onboarding.OnboardingSaga;
import java.time.Instant;
import java.util.LinkedHashMap;
import org.springframework.stereotype.Service;

/**
 * Écrit les commandes de la saga d'initialisation et l'échec notifié à l'Auth Service dans
 * l'outbox, dans la transaction métier (ADR-009, ADR-010). Clé Kafka = {@code customerId}, {@code
 * eventVersion} 1.
 */
@Service
public class OnboardingCommands {

    public static final String COMMANDS_TOPIC = "bank.onboarding-commands";
    public static final String FAILURES_TOPIC = "bank.onboarding-failures";

    private static final String AGGREGATE_TYPE = "OnboardingSaga";
    public static final String OPEN_WELCOME_ACCOUNT = "OpenWelcomeAccount";
    public static final String GRANT_WELCOME_BONUS = "GrantWelcomeBonus";
    public static final String CANCEL_WELCOME = "CancelWelcome";
    public static final String ONBOARDING_FAILED = "OnboardingFailed";

    private final OutboxWriter outbox;

    OnboardingCommands(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    public void openWelcomeAccount(OnboardingSaga saga, Instant occurredAt) {
        appendCommand(OPEN_WELCOME_ACCOUNT, saga, occurredAt);
    }

    public void grantWelcomeBonus(OnboardingSaga saga, Instant occurredAt) {
        appendCommand(GRANT_WELCOME_BONUS, saga, occurredAt);
    }

    public void cancelWelcome(OnboardingSaga saga, Instant occurredAt) {
        appendCommand(CANCEL_WELCOME, saga, occurredAt);
    }

    /**
     * Notifie l'Auth Service que l'inscription est abandonnée : message explicite à la connexion.
     */
    public void onboardingFailed(OnboardingSaga saga, Instant occurredAt) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("sagaId", saga.getId().toString());
        payload.put("userId", saga.getUserId().toString());
        outbox.append(
                AGGREGATE_TYPE,
                saga.getId(),
                ONBOARDING_FAILED,
                FAILURES_TOPIC,
                saga.getCustomerId().toString(),
                payload,
                occurredAt);
    }

    /** Commande correspondant à l'état courant : utilisée par la reprise des sagas bloquées. */
    public void sendCommandFor(OnboardingSaga saga, Instant occurredAt) {
        switch (saga.getState()) {
            case ACCOUNT_REQUESTED -> openWelcomeAccount(saga, occurredAt);
            case BONUS_REQUESTED -> grantWelcomeBonus(saga, occurredAt);
            case COMPENSATING -> cancelWelcome(saga, occurredAt);
            default ->
                    throw new IllegalStateException(
                            "Aucune commande à republier pour l'état " + saga.getState());
        }
    }

    private void appendCommand(String eventType, OnboardingSaga saga, Instant occurredAt) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("sagaId", saga.getId().toString());
        payload.put("customerId", saga.getCustomerId().toString());
        outbox.append(
                AGGREGATE_TYPE,
                saga.getId(),
                eventType,
                COMMANDS_TOPIC,
                saga.getCustomerId().toString(),
                payload,
                occurredAt);
    }
}
