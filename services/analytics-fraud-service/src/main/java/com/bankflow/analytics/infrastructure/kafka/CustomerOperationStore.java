package com.bankflow.analytics.infrastructure.kafka;

import java.math.BigDecimal;
import java.util.ArrayList;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.KeyValueStore;

/**
 * Vue du magasin d'opérations pour un client. Un seul {@link KeyValueStore} porte, sous des clés
 * ordonnées préfixées par le client :
 *
 * <ul>
 *   <li>les opérations {@code client|o|instant|eventId} (montant compté dans le cumul, ou vide) ;
 *   <li>les sous-totaux par heure, minute et seconde {@code client|h|tranche} ({@code m}, {@code
 *       s}) : une somme sur une fenêtre ne lit que des tranches entières et les opérations des deux
 *       secondes de bord, quel que soit le volume ;
 *   <li>les alertes déjà émises {@code client|a|règle|instant}.
 * </ul>
 *
 * Aucune valeur ne grossit avec le volume.
 */
class CustomerOperationStore {

    private static final char[] LEVELS = {'h', 'm', 's'};
    private static final long[] WIDTHS = {3_600_000L, 60_000L, 1_000L};
    private static final int DIGITS = 15;

    private final KeyValueStore<String, String> store;
    private final String customer;

    CustomerOperationStore(KeyValueStore<String, String> store, String customerId) {
        this.store = store;
        this.customer = customerId + "|";
    }

    /** Ajoute l'opération ; un rejeu du même événement ne change rien. */
    void addOperation(long instant, String eventId, BigDecimal amount) {
        var key = customer + "o|" + pad(instant) + "|" + eventId;
        if (store.get(key) != null) {
            return;
        }
        if (amount.signum() != 0) {
            for (int level = 0; level < LEVELS.length; level++) {
                var bucket = customer + LEVELS[level] + "|" + pad(instant / WIDTHS[level]);
                var current = store.get(bucket);
                var total = current == null ? amount : new BigDecimal(current).add(amount);
                store.put(bucket, total.toPlainString());
            }
        }
        store.put(key, amount.signum() == 0 ? "" : amount.toPlainString());
    }

    /** Instant de l'opération la plus récente jusqu'à {@code until}, ou -1. */
    long findLatestInstant(long until) {
        try (var entries =
                store.reverseRange(customer + "o|" + pad(0), customer + "o|" + pad(until) + "~")) {
            return entries.hasNext() ? readInstant(entries.next().key) : -1;
        }
    }

    /** Parcours, par instant croissant, des opérations de {@code [from, to]}. */
    KeyValueIterator<String, String> openOperations(long from, long to) {
        return store.range(customer + "o|" + pad(from), customer + "o|" + pad(to) + "~");
    }

    static long readInstant(String operationKey) {
        int start = operationKey.indexOf("|o|") + 3;
        return Long.parseLong(operationKey.substring(start, start + DIGITS));
    }

    /** Somme des montants des opérations de {@code [from, to]}. */
    BigDecimal sumAmounts(long from, long to) {
        return sumLevel(Math.max(0, from), to, 0);
    }

    private BigDecimal sumLevel(long from, long to, int level) {
        if (from > to) {
            return BigDecimal.ZERO;
        }
        if (level == LEVELS.length) {
            return sumEntries(openOperations(from, to));
        }
        long width = WIDTHS[level];
        long first = Math.floorDiv(from + width - 1, width);
        long last = Math.floorDiv(to + 1, width) - 1;
        if (first > last) {
            return sumLevel(from, to, level + 1);
        }
        var prefix = customer + LEVELS[level] + "|";
        return sumLevel(from, first * width - 1, level + 1)
                .add(sumEntries(store.range(prefix + pad(first), prefix + pad(last))))
                .add(sumLevel((last + 1) * width, to, level + 1));
    }

    private static BigDecimal sumEntries(KeyValueIterator<String, String> entries) {
        try (entries) {
            var total = BigDecimal.ZERO;
            while (entries.hasNext()) {
                var value = entries.next().value;
                if (!value.isEmpty()) {
                    total = total.add(new BigDecimal(value));
                }
            }
            return total;
        }
    }

    /** Vrai si la règle a déjà émis une alerte dont l'instant est dans {@code [from, to]}. */
    boolean hasAlert(String rule, long from, long to) {
        var prefix = customer + "a|" + rule + "|";
        try (var entries = store.range(prefix + pad(from), prefix + pad(to))) {
            return entries.hasNext();
        }
    }

    void markAlert(String rule, long instant) {
        store.put(customer + "a|" + rule + "|" + pad(instant), "");
    }

    /** Supprime les opérations, sous-totaux et marques de ce client antérieurs à {@code cutoff}. */
    void purgeBefore(long cutoff, Iterable<String> rules) {
        if (cutoff <= 0) {
            return;
        }
        deleteRange(customer + "o|" + pad(0), customer + "o|" + pad(cutoff - 1) + "~");
        for (int level = 0; level < LEVELS.length; level++) {
            long last = cutoff / WIDTHS[level] - 1;
            if (last >= 0) {
                var prefix = customer + LEVELS[level] + "|";
                deleteRange(prefix + pad(0), prefix + pad(last));
            }
        }
        for (var rule : rules) {
            var prefix = customer + "a|" + rule + "|";
            deleteRange(prefix + pad(0), prefix + pad(cutoff - 1));
        }
    }

    private void deleteRange(String from, String to) {
        var keys = new ArrayList<String>();
        try (var entries = store.range(from, to)) {
            entries.forEachRemaining(entry -> keys.add(entry.key));
        }
        keys.forEach(store::delete);
    }

    /** Purge tous les clients : sert aux clients inactifs, que leurs opérations ne purgent plus. */
    static void purgeAllBefore(KeyValueStore<String, String> store, long cutoff) {
        var keys = new ArrayList<String>();
        try (var entries = store.all()) {
            while (entries.hasNext()) {
                KeyValue<String, String> entry = entries.next();
                if (isOlderThan(entry.key, cutoff)) {
                    keys.add(entry.key);
                }
            }
        }
        keys.forEach(store::delete);
    }

    private static boolean isOlderThan(String key, long cutoff) {
        int type = key.indexOf('|') + 1;
        return switch (key.charAt(type)) {
            case 'o' -> readInstant(key) < cutoff;
            case 'a' -> Long.parseLong(key.substring(key.lastIndexOf('|') + 1)) < cutoff;
            default -> {
                long width = WIDTHS["hms".indexOf(key.charAt(type))];
                yield (Long.parseLong(key.substring(type + 2)) + 1) * width <= cutoff;
            }
        };
    }

    private static String pad(long value) {
        var text = Long.toString(Math.max(0, value));
        return "0".repeat(DIGITS - text.length()) + text;
    }
}
