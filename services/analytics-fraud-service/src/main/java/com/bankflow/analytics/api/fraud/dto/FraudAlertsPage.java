package com.bankflow.analytics.api.fraud.dto;

import java.util.List;

/** Page d'alertes de fraude, du plus récent au plus ancien. */
public record FraudAlertsPage(
        List<FraudAlertResponse> items, int page, int size, long totalElements) {}
