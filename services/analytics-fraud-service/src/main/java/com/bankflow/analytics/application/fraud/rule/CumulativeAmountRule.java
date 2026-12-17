package com.bankflow.analytics.application.fraud.rule;

import com.bankflow.analytics.application.fraud.config.FraudProperties;
import com.bankflow.analytics.application.fraud.model.CustomerOperation;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * CUMULATIVE_AMOUNT (BF-015-06) : la somme des retraits et virements émis en EUR du même client
 * dépasse le plafond sur 24 heures. Sévérité HIGH.
 */
@Component
public class CumulativeAmountRule implements FraudRule {

    private final FraudProperties properties;

    CumulativeAmountRule(FraudProperties properties) {
        this.properties = properties;
    }

    @Override
    public String code() {
        return "CUMULATIVE_AMOUNT";
    }

    @Override
    public String severity() {
        return "HIGH";
    }

    @Override
    public Duration window() {
        return properties.cumulativeAmount().window();
    }

    @Override
    public Optional<String> description(
            List<CustomerOperation> history, CustomerOperation current) {
        var limit = properties.cumulativeAmount().limit();
        var total =
                history.stream()
                        .filter(CumulativeAmountRule::isMoneyOut)
                        .map(CustomerOperation::amount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(limit) <= 0) {
            return Optional.empty();
        }
        return Optional.of(
                "Retraits et virements du même client supérieurs à "
                        + limit.setScale(2).toPlainString()
                        + " EUR sur "
                        + FraudRule.describeWindow(window())
                        + ".");
    }

    private static boolean isMoneyOut(CustomerOperation operation) {
        return ("WITHDRAWAL".equals(operation.kind()) || "TRANSFER_OUT".equals(operation.kind()))
                && "EUR".equals(operation.currency());
    }
}
