package com.bankflow.analytics.infrastructure.kafka.model;

import java.math.BigDecimal;

/**
 * Volume agrégé d'un couple jour-devise dans le magasin de la topologie de statistiques : le total
 * est un texte exact, additionné en {@code BigDecimal}.
 */
public record DailyVolume(long operations, String totalAmount) {

    /** Volume vide d'initialisation, avant la première opération. */
    public static DailyVolume createEmpty() {
        return new DailyVolume(0, "0.00");
    }

    /** Ajoute une opération : le montant est lu depuis son texte, sans conversion en double. */
    public DailyVolume add(String amount) {
        var total =
                new BigDecimal(totalAmount)
                        .add(new BigDecimal(amount))
                        .setScale(2, java.math.RoundingMode.HALF_UP);
        return new DailyVolume(operations + 1, total.toPlainString());
    }
}
