package com.bankflow.notification.infrastructure.kafka;

import com.bankflow.notification.infrastructure.kafka.exception.InvalidEventException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Lecture des champs communs aux enveloppes d'événements ; les erreurs ne citent aucune valeur. */
final class EventEnvelopes {

    private EventEnvelopes() {}

    /** Texte obligatoire : absent, vide ou non textuel, le champ est invalide. */
    static String requireText(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isString() || value.asString().isBlank()) {
            throw new InvalidEventException("Champ " + field + " absent ou invalide");
        }
        return value.asString();
    }

    static UUID requireUuid(JsonNode node, String field) {
        try {
            return UUID.fromString(requireText(node, field));
        } catch (IllegalArgumentException exception) {
            throw new InvalidEventException("Champ " + field + " n'est pas un UUID");
        }
    }

    /** Date de l'événement, tronquée à la microseconde comme PostgreSQL. */
    static Instant requireInstant(JsonNode node, String field) {
        try {
            return Instant.parse(requireText(node, field)).truncatedTo(ChronoUnit.MICROS);
        } catch (java.time.DateTimeException exception) {
            throw new InvalidEventException("Champ " + field + " n'est pas une date");
        }
    }

    /** Version du contrat : seule la version 1 est prise en charge. */
    static void requireVersionOne(JsonNode envelope) {
        var version = envelope.path("eventVersion");
        if (!version.isInt() || version.asInt() != 1) {
            throw new InvalidEventException("Version d'événement non gérée");
        }
    }
}
