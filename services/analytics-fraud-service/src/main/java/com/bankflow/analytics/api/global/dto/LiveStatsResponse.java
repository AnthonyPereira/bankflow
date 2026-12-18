package com.bankflow.analytics.api.global.dto;

import java.util.List;

/**
 * Statistiques du jour courant, en temps réel (BF-022-04) : agrégats de toute la banque par devise,
 * montants en textes à deux décimales. La réponse est vide propre tant que le magasin n'est pas
 * rempli pour le jour demandé.
 */
public record LiveStatsResponse(String day, List<Volume> volumes) {

    /** Nombre d'opérations et volume du jour pour une devise. */
    public record Volume(String currency, long operations, String total) {}

    /** Réponse vide propre : le jour courant, aucun volume. */
    public static LiveStatsResponse createEmpty(String day) {
        return new LiveStatsResponse(day, List.of());
    }
}
