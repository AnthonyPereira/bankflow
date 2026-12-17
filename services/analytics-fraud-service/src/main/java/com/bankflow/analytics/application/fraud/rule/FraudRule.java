package com.bankflow.analytics.application.fraud.rule;

import com.bankflow.analytics.application.fraud.model.CustomerOperation;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Une règle de fraude fenêtrée (BF-015) : à partir de l'historique des opérations d'un client dans
 * la fenêtre de la règle (l'opération courante incluse), elle décide si une alerte est justifiée.
 */
public interface FraudRule {

    String code();

    String severity();

    /** Durée de la fenêtre glissante examinée par la règle. */
    Duration window();

    /**
     * Description de l'alerte si la règle est déclenchée sur cet historique, vide sinon. {@code
     * history} contient les opérations du client dans la fenêtre, la plus récente étant {@code
     * current}.
     */
    Optional<String> description(List<CustomerOperation> history, CustomerOperation current);

    /** Fenêtre en français pour les descriptions d'alerte, par exemple « 2 minutes ». */
    static String describeWindow(Duration window) {
        if (window.toHours() > 0) {
            return window.toHours() + " heures";
        }
        return window.toMinutes() + " minutes";
    }
}
