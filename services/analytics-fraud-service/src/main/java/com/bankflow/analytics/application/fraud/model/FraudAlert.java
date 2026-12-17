package com.bankflow.analytics.application.fraud.model;

import java.time.Instant;
import java.util.UUID;

/** Alerte de fraude, telle que traitée par les cas d'usage. */
public record FraudAlert(
        UUID id,
        UUID transferId,
        UUID customerId,
        String ruleCode,
        String severity,
        String description,
        String status,
        boolean demo,
        Instant createdAt) {}
