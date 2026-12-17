package com.bankflow.analytics.application.statistics.exception;

/** Paramètres from/to invalides : la requête est rejetée en 400 ProblemDetail. */
public class InvalidStatisticsRangeException extends RuntimeException {

    public InvalidStatisticsRangeException(String message) {
        super(message);
    }
}
