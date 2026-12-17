package com.bankflow.analytics.application.fraud.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Revue d'un virement en attente de la décision d'un administrateur (ADR-008). */
public record TransferReview(
        UUID id,
        UUID transferId,
        UUID sourceAccountId,
        UUID sourceCustomerId,
        UUID destinationAccountId,
        UUID destinationCustomerId,
        BigDecimal amount,
        String currency,
        boolean demo,
        String status,
        String reason,
        Instant requestedAt,
        Instant decidedAt) {}
