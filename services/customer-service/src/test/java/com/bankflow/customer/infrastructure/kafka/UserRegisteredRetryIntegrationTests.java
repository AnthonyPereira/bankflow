package com.bankflow.customer.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;

import com.bankflow.customer.CustomerApiTestSupport;
import com.bankflow.customer.application.customer.CustomerRegistrationService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/** Une erreur temporaire de la base est retentée, puis l'inscription est traitée. */
class UserRegisteredRetryIntegrationTests extends CustomerApiTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private KafkaTemplate<String, String> kafkaTemplate;

    @MockitoSpyBean private CustomerRegistrationService registrationService;

    @Test
    void uneErreurTemporaireEstRetenteePuisLeClientEstCree() throws Exception {
        var userId = UUID.randomUUID();
        var failures = new AtomicInteger();
        doAnswer(
                        invocation -> {
                            if (userId.equals(invocation.getArgument(1))
                                    && failures.getAndIncrement() == 0) {
                                throw new TransientDataAccessResourceException("base indisponible");
                            }
                            return invocation.callRealMethod();
                        })
                .when(registrationService)
                .registerUser(any(), any(), any(), anyBoolean());
        sendUserRegistered(userId, "retry-" + userId + "@bankflow.test", null);

        assertThat(awaitCustomer(userId).getUserId()).isEqualTo(userId);
        assertThat(failures.get()).isEqualTo(2);
    }

    private void sendUserRegistered(UUID userId, String email, Boolean demo) throws Exception {
        kafkaTemplate
                .send(
                        "bank.users",
                        userId.toString(),
                        buildEnvelope("UserRegistered", 1, userId, email, demo))
                .get();
    }

    private static String buildEnvelope(
            String eventType, int version, UUID userId, String email, Boolean demo) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("userId", userId);
        payload.put("email", email);
        if (demo != null) {
            payload.put("demo", demo);
        }
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("eventId", UUID.randomUUID());
        envelope.put("eventType", eventType);
        envelope.put("eventVersion", version);
        envelope.put("occurredAt", Instant.now());
        envelope.put("producer", "auth-service");
        envelope.put("payload", payload);
        return JSON.writeValueAsString(envelope);
    }
}
