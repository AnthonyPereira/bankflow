package com.bankflow.analytics.api.error;

import com.bankflow.analytics.application.fraud.exception.AlertNotFoundException;
import com.bankflow.analytics.application.fraud.exception.InvalidAlertStatusException;
import com.bankflow.analytics.application.fraud.exception.InvalidDecisionException;
import com.bankflow.analytics.application.fraud.exception.ReviewAlreadyDecidedException;
import com.bankflow.analytics.application.fraud.exception.ReviewNotFoundException;
import com.bankflow.analytics.application.global.exception.InvalidGlobalWindowException;
import com.bankflow.analytics.application.global.exception.StatsStoreNotReadyException;
import com.bankflow.analytics.application.statistics.exception.InvalidStatisticsRangeException;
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

    @ExceptionHandler(InvalidStatisticsRangeException.class)
    ResponseEntity<ProblemDetail> handleInvalidStatisticsRange(
            InvalidStatisticsRangeException exception) {
        return buildProblem(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", exception);
    }

    @ExceptionHandler(InvalidGlobalWindowException.class)
    ResponseEntity<ProblemDetail> handleInvalidGlobalWindow(
            InvalidGlobalWindowException exception) {
        return buildProblem(HttpStatus.BAD_REQUEST, "INVALID_GLOBAL_WINDOW", exception);
    }

    @ExceptionHandler(StatsStoreNotReadyException.class)
    ResponseEntity<ProblemDetail> handleStatsStoreNotReady(StatsStoreNotReadyException exception) {
        return buildProblem(HttpStatus.SERVICE_UNAVAILABLE, "STATS_NOT_READY", exception);
    }

    @ExceptionHandler(InvalidDecisionException.class)
    ResponseEntity<ProblemDetail> handleInvalidDecision(InvalidDecisionException exception) {
        return buildProblem(HttpStatus.BAD_REQUEST, "INVALID_DECISION", exception);
    }

    @ExceptionHandler(ReviewNotFoundException.class)
    ResponseEntity<ProblemDetail> handleReviewNotFound(ReviewNotFoundException exception) {
        return buildProblem(HttpStatus.NOT_FOUND, "REVIEW_NOT_FOUND", exception);
    }

    @ExceptionHandler(InvalidAlertStatusException.class)
    ResponseEntity<ProblemDetail> handleInvalidAlertStatus(InvalidAlertStatusException exception) {
        return buildProblem(HttpStatus.BAD_REQUEST, "INVALID_ALERT_STATUS", exception);
    }

    @ExceptionHandler(AlertNotFoundException.class)
    ResponseEntity<ProblemDetail> handleAlertNotFound(AlertNotFoundException exception) {
        return buildProblem(HttpStatus.NOT_FOUND, "ALERT_NOT_FOUND", exception);
    }

    @ExceptionHandler(ReviewAlreadyDecidedException.class)
    ResponseEntity<ProblemDetail> handleReviewAlreadyDecided(
            ReviewAlreadyDecidedException exception) {
        return buildProblem(HttpStatus.CONFLICT, "REVIEW_ALREADY_DECIDED", exception);
    }

    private static ResponseEntity<ProblemDetail> buildProblem(
            HttpStatus status, String code, RuntimeException exception) {
        var problem = ProblemDetail.forStatusAndDetail(status, exception.getMessage());
        problem.setProperty("code", code);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
