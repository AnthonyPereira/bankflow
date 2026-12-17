package com.bankflow.analytics.application.fraud.rule;

import com.bankflow.analytics.application.fraud.config.FraudProperties;
import com.bankflow.analytics.application.fraud.model.CustomerOperation;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * RAPID_SUCCESSION (BF-015-02) : au moins cinq opérations (dépôt, retrait ou virement émis) du même
 * client dans les deux minutes. Sévérité MEDIUM.
 */
@Component
public class RapidSuccessionRule implements FraudRule {

    private final FraudProperties properties;

    RapidSuccessionRule(FraudProperties properties) {
        this.properties = properties;
    }

    @Override
    public String code() {
        return "RAPID_SUCCESSION";
    }

    @Override
    public String severity() {
        return "MEDIUM";
    }

    @Override
    public Duration window() {
        return properties.rapidSuccession().window();
    }

    @Override
    public Optional<String> description(
            List<CustomerOperation> history, CustomerOperation current) {
        int threshold = properties.rapidSuccession().count();
        if (history.size() < threshold) {
            return Optional.empty();
        }
        return Optional.of(
                history.size()
                        + " opérations (dépôt, retrait ou virement) du même client en moins de "
                        + FraudRule.describeWindow(window())
                        + ".");
    }
}
