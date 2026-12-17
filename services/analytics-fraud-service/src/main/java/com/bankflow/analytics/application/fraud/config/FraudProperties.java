package com.bankflow.analytics.application.fraud.config;

import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Seuils et fenêtres des règles de fraude (BF-015), réglés dans {@code application.yaml}. */
@ConfigurationProperties(prefix = "bankflow.fraud")
public record FraudProperties(RapidSuccession rapidSuccession, CumulativeAmount cumulativeAmount) {

    /** Au moins {@code count} opérations du même client dans {@code window}. */
    public record RapidSuccession(int count, Duration window) {}

    /** Retraits et virements émis en EUR au-delà de {@code limit} sur {@code window}. */
    public record CumulativeAmount(BigDecimal limit, Duration window) {}
}
