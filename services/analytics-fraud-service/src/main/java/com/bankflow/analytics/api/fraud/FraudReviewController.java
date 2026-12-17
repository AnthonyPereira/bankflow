package com.bankflow.analytics.api.fraud;

import com.bankflow.analytics.api.fraud.dto.DecisionRequest;
import com.bankflow.analytics.api.fraud.dto.ReviewResponse;
import com.bankflow.analytics.api.fraud.dto.ReviewsPage;
import com.bankflow.analytics.api.security.JwtAdmins;
import com.bankflow.analytics.application.fraud.TransferReviewService;
import com.bankflow.analytics.application.fraud.exception.InvalidDecisionException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Revues des virements bloqués par la détection de fraude (ADR-008) : réservées aux
 * administrateurs, la Gateway retire le préfixe {@code /api}.
 */
@RestController
@RequestMapping("/analytics/fraud-reviews")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Revues de fraude", description = "Virements en attente de la décision d'un conseiller")
class FraudReviewController {

    private static final Set<String> STATUSES = Set.of("OPEN", "APPROVED", "REJECTED");
    private static final Set<String> DECISIONS = Set.of("APPROVE", "REJECT");
    private static final int MAX_SIZE = 100;

    private final TransferReviewService reviewService;

    FraudReviewController(TransferReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @Operation(summary = "Revues par statut, de la plus ancienne à la plus récente")
    @GetMapping
    ReviewsPage list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "OPEN") String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (!STATUSES.contains(status)) {
            throw new InvalidDecisionException("Statut de revue inconnu");
        }
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_SIZE);
        boolean demoOnly = JwtAdmins.isDemoOnly(jwt);
        long totalElements = reviewService.count(status, demoOnly);
        var content =
                reviewService.list(status, demoOnly, safePage, safeSize).stream()
                        .map(ReviewResponse::from)
                        .toList();
        return new ReviewsPage(
                content, safePage, safeSize, totalElements, totalPages(totalElements, safeSize));
    }

    private static int totalPages(long totalElements, int size) {
        return (int) ((totalElements + size - 1) / size);
    }

    @Operation(summary = "Valide ou refuse un virement en attente")
    @PostMapping("/{id}/decision")
    ReviewResponse decide(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @RequestBody DecisionRequest request) {
        var decision = request.decision();
        if (decision == null || !DECISIONS.contains(decision)) {
            throw new InvalidDecisionException("Décision inconnue");
        }
        var reason = request.reason();
        if ("REJECT".equals(decision) && (reason == null || reason.isBlank())) {
            throw new InvalidDecisionException("Le motif est obligatoire pour un refus");
        }
        if (reason != null) {
            reason = reason.strip();
            if (reason.isEmpty()) {
                reason = null;
            } else if (reason.length() > 280) {
                throw new InvalidDecisionException("Le motif ne peut pas dépasser 280 caractères");
            }
        }
        return ReviewResponse.from(
                reviewService.decide(
                        id, JwtAdmins.adminId(jwt), JwtAdmins.isDemoOnly(jwt), decision, reason));
    }
}
