package com.bankflow.banking.application.transfer.config;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Réglages des virements.
 *
 * @param reviewThreshold seuil au-dessus duquel un virement est mis en attente de revue (ADR-008),
 *     le même pour toutes les devises
 */
@ConfigurationProperties("bankflow.transfers")
public record TransfersProperties(@DefaultValue("5000.00") BigDecimal reviewThreshold) {}
