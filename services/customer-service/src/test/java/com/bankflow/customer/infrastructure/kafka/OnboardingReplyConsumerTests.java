package com.bankflow.customer.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bankflow.customer.application.onboarding.OnboardingSagaService;
import com.bankflow.customer.infrastructure.kafka.exception.InvalidEventException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OnboardingReplyConsumerTests {

    private final OnboardingSagaService sagaService = mock(OnboardingSagaService.class);
    private final OnboardingReplyConsumer consumer =
            new OnboardingReplyConsumer(sagaService, JsonMapper.builder().build());

    @Test
    void uneReponseValideFaitAvancerLaSaga() {
        var eventId = UUID.randomUUID();
        var sagaId = UUID.randomUUID();
        var customerId = UUID.randomUUID();

        consumer.consume(record(envelope(eventId, "WelcomeAccountOpened", sagaId, customerId)));

        verify(sagaService).applyReply(eventId, "WelcomeAccountOpened", sagaId, customerId);
    }

    @Test
    void unTypeOuUneVersionInconnusLevent() {
        var eventId = UUID.randomUUID();
        var sagaId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var autreType =
                envelope(eventId, "WelcomeAccountOpened", sagaId, customerId)
                        .replace("WelcomeAccountOpened", "AutreEvenement");
        var autreVersion =
                envelope(eventId, "WelcomeAccountOpened", sagaId, customerId)
                        .replace("\"eventVersion\":1", "\"eventVersion\":2");

        assertThatThrownBy(() -> consumer.consume(record(autreType)))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> consumer.consume(record(autreVersion)))
                .isInstanceOf(InvalidEventException.class);

        verifyNoInteractions(sagaService);
    }

    @Test
    void unMessageIllisibleLeveUneErreurPermanente() {
        assertThatThrownBy(() -> consumer.consume(record("pas du json")))
                .isInstanceOf(InvalidEventException.class)
                .hasMessage("JSON illisible");

        verifyNoInteractions(sagaService);
    }

    @Test
    void unMessageVideLeveUneErreurPermanente() {
        assertThatThrownBy(() -> consumer.consume(record(null)))
                .isInstanceOf(InvalidEventException.class);

        verifyNoInteractions(sagaService);
    }

    @Test
    void unSagaIdOuUnCustomerIdInvalideLevent() {
        var eventId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var sagaIdInvalide =
                """
                {"eventId":"%s","eventType":"WelcomeAccountOpened","eventVersion":1,
                 "payload":{"sagaId":"pas-un-uuid","customerId":"%s"}}\
                """
                        .formatted(eventId, customerId);
        var customerIdInvalide =
                """
                {"eventId":"%s","eventType":"WelcomeAccountOpened","eventVersion":1,
                 "payload":{"sagaId":"%s","customerId":"pas-un-uuid"}}\
                """
                        .formatted(eventId, UUID.randomUUID());

        assertThatThrownBy(() -> consumer.consume(record(sagaIdInvalide)))
                .isInstanceOf(InvalidEventException.class)
                .hasMessage("sagaId invalide");
        assertThatThrownBy(() -> consumer.consume(record(customerIdInvalide)))
                .isInstanceOf(InvalidEventException.class)
                .hasMessage("customerId invalide");

        verifyNoInteractions(sagaService);
    }

    private static String envelope(UUID eventId, String eventType, UUID sagaId, UUID customerId) {
        return """
        {"eventId":"%s","eventType":"%s","eventVersion":1,
         "payload":{"sagaId":"%s","customerId":"%s","accountId":null,"reason":null}}\
        """
                .formatted(eventId, eventType, sagaId, customerId);
    }

    private static ConsumerRecord<String, String> record(String value) {
        return new ConsumerRecord<>("bank.onboarding-replies", 0, 0L, "cle", value);
    }
}
