package com.bankflow.analytics.api.global;

import com.bankflow.analytics.api.global.dto.GlobalStatsResponse;
import com.bankflow.analytics.api.security.JwtAdmins;
import com.bankflow.analytics.application.global.GlobalStatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Vue d'ensemble de la banque (BF-014-08) : réservée aux administrateurs, la Gateway retire le
 * préfixe {@code /api}.
 */
@RestController
@RequestMapping("/analytics/global")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Vue d'ensemble", description = "Statistiques globales du tableau de bord admin")
class GlobalStatsController {

    private final GlobalStatsService statsService;

    GlobalStatsController(GlobalStatsService statsService) {
        this.statsService = statsService;
    }

    @Operation(summary = "Vue d'ensemble sur la fenêtre demandée, 30 jours par défaut")
    @GetMapping
    GlobalStatsResponse stats(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "days", defaultValue = "30") int days) {
        return statsService.stats(days, JwtAdmins.isDemoOnly(jwt));
    }
}
