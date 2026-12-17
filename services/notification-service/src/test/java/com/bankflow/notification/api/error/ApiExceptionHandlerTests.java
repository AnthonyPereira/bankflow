package com.bankflow.notification.api.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.api.notification.exception.TooManyStreamsException;
import com.bankflow.notification.api.notification.exception.TooManyUserStreamsException;
import com.bankflow.notification.application.notification.exception.NotificationNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class ApiExceptionHandlerTests {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void uneNotificationIntrouvableDonneUn404() {
        var response = handler.handleNotificationNotFound(new NotificationNotFoundException());

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getBody().getDetail()).isEqualTo("Notification introuvable.");
        assertThat(response.getBody().getProperties())
                .containsEntry("code", "NOTIFICATION_NOT_FOUND");
    }

    @Test
    void tropDeFluxDonneUn503() {
        var response = handler.handleTooManyStreams(new TooManyStreamsException());

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().getDetail())
                .isEqualTo("Trop de flux de notifications ouverts.");
    }

    @Test
    void tropDeFluxPourUnUtilisateurDonneUn429() {
        var response = handler.handleTooManyUserStreams(new TooManyUserStreamsException());

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getBody().getProperties())
                .containsEntry("code", "TOO_MANY_USER_STREAMS");
    }
}
