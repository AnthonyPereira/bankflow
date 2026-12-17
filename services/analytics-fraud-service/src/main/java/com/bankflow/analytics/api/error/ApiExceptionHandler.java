package com.bankflow.analytics.api.error;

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

    private static ResponseEntity<ProblemDetail> buildProblem(
            HttpStatus status, String code, RuntimeException exception) {
        var problem = ProblemDetail.forStatusAndDetail(status, exception.getMessage());
        problem.setProperty("code", code);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
