package com.bankflow.auth.application.outbox;

import com.bankflow.auth.domain.user.event.UserRegistered;
import java.util.LinkedHashMap;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Écrit {@code UserRegistered} dans l'outbox, dans la transaction de l'inscription (ADR-009). Le
 * rejeu au démarrage appelle aussi {@link #userRegistered(UserRegistered)}, dans sa propre
 * transaction.
 */
@Service
public class AuthEvents {

    public static final String TOPIC = "bank.users";

    private static final String AGGREGATE_TYPE = "User";

    private final OutboxWriter outbox;

    AuthEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    /** Doit être appelée dans une transaction : l'écriture dans l'outbox la rejoint. */
    @EventListener
    public void userRegistered(UserRegistered event) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("userId", event.userId().toString());
        payload.put("email", event.email());
        payload.put("demo", event.demo());
        payload.put("role", event.role().name());
        outbox.append(
                AGGREGATE_TYPE,
                event.userId(),
                "UserRegistered",
                TOPIC,
                event.userId().toString(),
                payload,
                event.occurredAt());
    }
}
