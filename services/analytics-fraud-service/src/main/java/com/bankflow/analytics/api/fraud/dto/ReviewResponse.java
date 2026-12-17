package com.bankflow.analytics.api.fraud.dto;

import com.bankflow.analytics.application.fraud.model.TransferReview;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Revue d'un virement en attente, telle que vue par l'administrateur. */
public record ReviewResponse(
        String id,
        String transferId,
        String amount,
        String currency,
        String sourceAccountId,
        String sourceCustomerId,
        String destinationAccountId,
        String destinationCustomerId,
        String status,
        String reason,
        String requestedAt,
        String decidedAt) {

    public static ReviewResponse from(TransferReview review) {
        return new ReviewResponse(
                review.id().toString(),
                review.transferId().toString(),
                formatAmount(review.amount()),
                review.currency(),
                review.sourceAccountId().toString(),
                review.sourceCustomerId().toString(),
                review.destinationAccountId().toString(),
                review.destinationCustomerId().toString(),
                review.status(),
                review.reason(),
                review.requestedAt().toString(),
                review.decidedAt() != null ? review.decidedAt().toString() : null);
    }

    /** Montant en texte décimal à deux décimales, jamais un nombre JSON. */
    private static String formatAmount(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
