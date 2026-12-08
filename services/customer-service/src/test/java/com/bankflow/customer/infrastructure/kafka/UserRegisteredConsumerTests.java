package com.bankflow.customer.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bankflow.customer.application.customer.CustomerRegistrationService;
import com.bankflow.customer.infrastructure.kafka.exception.InvalidEventException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.json.JsonMapper;

class UserRegisteredConsumerTests {

    private final CustomerRegistrationService registrationService =
            mock(CustomerRegistrationService.class);
    private final UserRegisteredConsumer consumer =
            new UserRegisteredConsumer(registrationService, JsonMapper.builder().build());

    @Test
    void unConflitDUnicitePuisUnSuccesRejoueLeTraitementUneSeuleFois() {
        var eventId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        doThrow(new DataIntegrityViolationException("user_id en double"))
                .doNothing()
                .when(registrationService)
                .registerUser(eq(eventId), eq(userId), eq("a@bankflow.test"), anyBoolean());

        consumer.consume(record(envelope(eventId, userId, "a@bankflow.test", "")));

        verify(registrationService, times(2))
                .registerUser(eq(eventId), eq(userId), eq("a@bankflow.test"), eq(false));
    }

    @Test
    void unUserRegisteredAdministrateurEstIgnore() {
        consumer.consume(
                record(
                        envelope(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                "admin@bankflow.test",
                                ",\"role\":\"ROLE_ADMIN\"")));

        verifyNoInteractions(registrationService);
    }

    @Test
    void unRoleClientCreeLeDossier() {
        var eventId = UUID.randomUUID();
        var userId = UUID.randomUUID();

        consumer.consume(
                record(envelope(eventId, userId, "a@bankflow.test", ",\"role\":\"ROLE_CLIENT\"")));

        verify(registrationService).registerUser(eventId, userId, "a@bankflow.test", false);
    }

    @Test
    void unMessageIllisibleLeveUneErreurPermanenteSansAppelerLeService() {
        assertThatThrownBy(() -> consumer.consume(record("pas du json")))
                .isInstanceOf(InvalidEventException.class)
                .hasMessage("JSON illisible");

        verifyNoInteractions(registrationService);
    }

    @Test
    void unMessageVideLeveUneErreurPermanente() {
        assertThatThrownBy(() -> consumer.consume(record(null)))
                .isInstanceOf(InvalidEventException.class);

        verifyNoInteractions(registrationService);
    }

    @Test
    void unEventIdAbsentOuInvalideLeveUneErreurPermanente() {
        var userId = UUID.randomUUID();
        var sansEventId =
                """
                {"eventType":"UserRegistered","eventVersion":1,
                 "payload":{"userId":"%s","email":"a@bankflow.test"}}\
                """
                        .formatted(userId);
        var eventIdInvalide =
                """
                {"eventId":"pas-un-uuid","eventType":"UserRegistered","eventVersion":1,
                 "payload":{"userId":"%s","email":"a@bankflow.test"}}\
                """
                        .formatted(userId);

        assertThatThrownBy(() -> consumer.consume(record(sansEventId)))
                .isInstanceOf(InvalidEventException.class)
                .hasMessage("eventId invalide");
        assertThatThrownBy(() -> consumer.consume(record(eventIdInvalide)))
                .isInstanceOf(InvalidEventException.class)
                .hasMessage("eventId invalide");

        verify(registrationService, times(0)).registerUser(any(), any(), any(), anyBoolean());
    }

    @Test
    void unTypeOuUneVersionInconnusLevent() {
        var eventId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var autreType = envelope(eventId, userId, "a@bankflow.test", "").replace("UserR", "AutreR");
        var autreVersion =
                envelope(eventId, userId, "a@bankflow.test", "")
                        .replace("\"eventVersion\":1", "\"eventVersion\":2");

        assertThatThrownBy(() -> consumer.consume(record(autreType)))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> consumer.consume(record(autreVersion)))
                .isInstanceOf(InvalidEventException.class);

        verifyNoInteractions(registrationService);
    }

    private static String envelope(UUID eventId, UUID userId, String email, String extra) {
        return """
        {"eventId":"%s","eventType":"UserRegistered","eventVersion":1,
         "payload":{"userId":"%s","email":"%s"%s}}\
        """
                .formatted(eventId, userId, email, extra);
    }

    private static ConsumerRecord<String, String> record(String value) {
        return new ConsumerRecord<>("bank.users", 0, 0L, "cle", value);
    }
}
