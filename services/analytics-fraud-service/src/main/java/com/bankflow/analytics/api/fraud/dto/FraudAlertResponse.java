package com.bankflow.analytics.api.fraud.dto;

import com.bankflow.analytics.application.fraud.model.FraudAlert;

/** Alerte de fraude, telle que vue par l'administrateur. */
public record FraudAlertResponse(
        String id,
        String ruleCode,
        String severity,
        String description,
        String status,
        String customerId,
        String transferId,
        boolean demo,
        String createdAt) {

    public static FraudAlertResponse from(FraudAlert alert) {
        return new FraudAlertResponse(
                alert.id().toString(),
                alert.ruleCode(),
                alert.severity(),
                alert.description(),
                alert.status(),
                alert.customerId().toString(),
                alert.transferId() != null ? alert.transferId().toString() : null,
                alert.demo(),
                alert.createdAt().toString());
    }
}
