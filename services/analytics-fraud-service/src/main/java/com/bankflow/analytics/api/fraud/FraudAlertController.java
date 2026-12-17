package com.bankflow.analytics.api.fraud;

import com.bankflow.analytics.api.fraud.dto.AlertStatusRequest;
import com.bankflow.analytics.api.fraud.dto.FraudAlertResponse;
import com.bankflow.analytics.api.fraud.dto.FraudAlertsPage;
import com.bankflow.analytics.api.security.JwtAdmins;
import com.bankflow.analytics.application.fraud.FraudAlertService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Alertes de fraude (BF-015) : réservées aux administrateurs, la Gateway retire le préfixe {@code
 * /api}.
 */
@RestController
@RequestMapping("/analytics/fraud-alerts")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Alertes de fraude", description = "Alertes générées par les règles de fraude")
class FraudAlertController {

    private static final int MAX_SIZE = 100;

    private final FraudAlertService alertService;

    FraudAlertController(FraudAlertService alertService) {
        this.alertService = alertService;
    }

    @Operation(summary = "Alertes filtrées, de la plus récente à la plus ancienne")
    @GetMapping
    FraudAlertsPage list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String ruleCode,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_SIZE);
        boolean demoOnly = JwtAdmins.isDemoOnly(jwt);
        var statusFilter = Optional.ofNullable(status);
        var ruleFilter = Optional.ofNullable(ruleCode);
        long totalElements = alertService.count(statusFilter, ruleFilter, demoOnly);
        var items =
                alertService.list(statusFilter, ruleFilter, demoOnly, safePage, safeSize).stream()
                        .map(FraudAlertResponse::from)
                        .toList();
        return new FraudAlertsPage(items, safePage, safeSize, totalElements);
    }

    @Operation(summary = "Change le statut d'une alerte : REVIEWED, DISMISSED ou OPEN")
    @PatchMapping("/{id}")
    FraudAlertResponse changeStatus(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @RequestBody AlertStatusRequest request) {
        var status = request.status();
        FraudAlertService.requireKnownStatus(status);
        return FraudAlertResponse.from(
                alertService.changeStatus(id, JwtAdmins.isDemoOnly(jwt), status));
    }
}
