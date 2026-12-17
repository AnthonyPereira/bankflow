package com.bankflow.analytics.api.global.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Vue d'ensemble de la banque pour le tableau de bord administrateur (BF-014-08). Les montants sont
 * des textes à deux décimales, jamais de somme entre devises : tout est regroupé par devise.
 */
public record GlobalStatsResponse(
        long customers,
        long openAlerts,
        long pendingReviews,
        List<Volume> volumes,
        List<DayTotal> daily) {

    /**
     * Totaux d'une devise sur la fenêtre : {@code transfers} ne compte chaque virement qu'une seule
     * fois (type {@code TRANSFER_OUT}), {@code operations} est le nombre d'opérations.
     */
    public record Volume(
            String currency,
            String deposits,
            String withdrawals,
            String transfers,
            long operations) {}

    /** Total journalier d'une devise, du plus ancien au plus récent. */
    public record DayTotal(LocalDate day, String currency, long operations, String total) {}
}
