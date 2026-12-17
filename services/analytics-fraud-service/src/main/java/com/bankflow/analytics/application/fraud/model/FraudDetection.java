package com.bankflow.analytics.application.fraud.model;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Dépassement d'une règle fenêtrée détecté par la topologie Kafka Streams (BF-022). {@code
 * detectedAt} vient de l'événement, jamais de l'horloge. {@code dedupWindow} borne la déduplication
 * : une seule alerte par client, règle et tranche de cette durée, alignée sur l'heure de
 * l'événement.
 */
public record FraudDetection(
        UUID customerId,
        String ruleCode,
        String severity,
        String description,
        Instant detectedAt,
        Duration dedupWindow) {

    /**
     * Identifiant déterministe de l'alerte : un rejeu de la même tranche produit le même
     * identifiant, donc aucun doublon en base.
     */
    public UUID alertId() {
        long bucket = detectedAt.toEpochMilli() / dedupWindow.toMillis();
        var key = customerId + "|" + ruleCode + "|" + bucket;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}
