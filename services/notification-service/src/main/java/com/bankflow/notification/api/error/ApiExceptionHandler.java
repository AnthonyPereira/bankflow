package com.bankflow.notification.api.error;

import com.bankflow.notification.api.notification.exception.InvalidSubjectException;
import com.bankflow.notification.api.notification.exception.TooManyStreamsException;
import com.bankflow.notification.api.notification.exception.TooManyUserStreamsException;
import com.bankflow.notification.application.notification.exception.NotificationNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Traduit les erreurs de l'API au format {@code ProblemDetail} (RFC 9457) avec un {@code code}. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(NotificationNotFoundException.class)
    ResponseEntity<ProblemDetail> handleNotificationNotFound(
            NotificationNotFoundException exception) {
        return buildProblem(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND", exception);
    }

    @ExceptionHandler(InvalidSubjectException.class)
    ResponseEntity<ProblemDetail> handleInvalidSubject(InvalidSubjectException exception) {
        return buildProblem(HttpStatus.UNAUTHORIZED, "INVALID_SUBJECT", exception);
    }

    @ExceptionHandler(TooManyStreamsException.class)
    ResponseEntity<ProblemDetail> handleTooManyStreams(TooManyStreamsException exception) {
        return buildProblem(HttpStatus.SERVICE_UNAVAILABLE, "TOO_MANY_STREAMS", exception);
    }

    @ExceptionHandler(TooManyUserStreamsException.class)
    ResponseEntity<ProblemDetail> handleTooManyUserStreams(TooManyUserStreamsException exception) {
        return buildProblem(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_USER_STREAMS", exception);
    }

    /** Le type est fixé : un client qui n'accepte que {@code text/event-stream} reçoit l'erreur. */
    private static ResponseEntity<ProblemDetail> buildProblem(
            HttpStatus status, String code, RuntimeException exception) {
        var problem = ProblemDetail.forStatusAndDetail(status, exception.getMessage());
        problem.setProperty("code", code);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
