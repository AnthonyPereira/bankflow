package com.bankflow.analytics.api.global;

import com.bankflow.analytics.api.global.dto.LiveStatsResponse;
import com.bankflow.analytics.api.security.JwtAdmins;
import com.bankflow.analytics.application.global.LiveStatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Statistiques du jour courant en temps réel (BF-022-04) : réservée aux administrateurs comme
 * {@code /analytics/global}, la Gateway retire le préfixe {@code /api}. Agrégats de toute la
 * banque, sans donnée client ; un administrateur de démonstration ne reçoit rien.
 */
@RestController
@RequestMapping("/analytics/global")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Vue d'ensemble", description = "Statistiques globales du tableau de bord admin")
class LiveStatsController {

    private final LiveStatsService liveStatsService;

    LiveStatsController(LiveStatsService liveStatsService) {
        this.liveStatsService = liveStatsService;
    }

    @Operation(summary = "Statistiques du jour courant, temps réel")
    @GetMapping("/live")
    LiveStatsResponse getLiveStats(@AuthenticationPrincipal Jwt jwt) {
        return liveStatsService.getLiveStats(JwtAdmins.isDemoOnly(jwt));
    }
}
