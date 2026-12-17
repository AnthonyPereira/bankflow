package com.bankflow.banking.application.welcome;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Réglages de la saga de bienvenue (ADR-008, section 2.6). */
@ConfigurationProperties("bankflow.onboarding")
public record WelcomeProperties(@DefaultValue("50.00") BigDecimal welcomeBonus) {}
