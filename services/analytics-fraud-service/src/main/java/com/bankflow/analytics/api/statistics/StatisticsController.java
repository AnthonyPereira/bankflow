package com.bankflow.analytics.api.statistics;

import com.bankflow.analytics.api.statistics.dto.ExpensesResponse;
import com.bankflow.analytics.api.statistics.dto.SummaryResponse;
import com.bankflow.analytics.api.statistics.dto.TrendsResponse;
import com.bankflow.analytics.application.statistics.StatisticsQueryService;
import com.bankflow.analytics.application.statistics.StatisticsRange;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Clock;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Statistiques du client porteur du JWT (sub = userId), limitées à ses propres opérations. */
@RestController
@RequestMapping("/analytics/me")
@Tag(name = "Statistiques", description = "Revenus, dépenses et tendances du client")
class StatisticsController {

    private final StatisticsQueryService queryService;
    private final Clock clock;

    StatisticsController(StatisticsQueryService queryService, Clock clock) {
        this.queryService = queryService;
        this.clock = clock;
    }

    @Operation(summary = "Revenus et dépenses sur la période")
    @GetMapping("/summary")
    SummaryResponse summary(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(name = "accountId", required = false) UUID accountId) {
        return queryService.summary(userId(jwt), StatisticsRange.of(from, to, clock), accountId);
    }

    @Operation(summary = "Revenus et dépenses jour par jour")
    @GetMapping("/expenses")
    ExpensesResponse expenses(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(name = "accountId", required = false) UUID accountId) {
        return queryService.expenses(userId(jwt), StatisticsRange.of(from, to, clock), accountId);
    }

    @Operation(summary = "Totaux par type d'opération")
    @GetMapping("/trends")
    TrendsResponse trends(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(name = "accountId", required = false) UUID accountId) {
        return queryService.trends(userId(jwt), StatisticsRange.of(from, to, clock), accountId);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
