package com.bankflow.analytics.api.fraud.dto;

import java.util.List;

/** Page de revues, même forme que les autres listes paginées de l'API. */
public record ReviewsPage(
        List<ReviewResponse> content, int page, int size, long totalElements, int totalPages) {}
