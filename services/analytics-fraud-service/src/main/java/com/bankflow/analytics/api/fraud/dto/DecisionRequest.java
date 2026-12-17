package com.bankflow.analytics.api.fraud.dto;

/** Décision d'un administrateur sur une revue. */
public record DecisionRequest(String decision, String reason) {}
