package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.config.FraudProperties;
import com.bankflow.analytics.application.fraud.model.FraudDetection;
import com.bankflow.analytics.infrastructure.kafka.model.Operation;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.apache.kafka.streams.processor.PunctuationType;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;

/**
 * Évalue les deux règles fenêtrées sur les opérations d'un client, en temps d'événement. Chaque
 * opération est évaluée avec ses voisines, antérieures et postérieures : l'ordre d'arrivée ne
 * compte pas. Une alerte n'est émise qu'au franchissement du seuil : tant qu'une alerte de la règle
 * existe à moins d'une fenêtre, rien n'est recalculé. La marque n'est posée que si le puits a pris
 * la détection, et un message rejoué est réévalué : un échec du puits ne perd pas d'alerte.
 */
class FraudRulesProcessor implements Processor<String, Operation, Void, Void> {

    static final Duration PURGE_INTERVAL = Duration.ofMinutes(10);

    private static final long MAX_INSTANT = 999_999_999_999_999L;
    private static final Set<String> MONEY_OUT = Set.of("WITHDRAWAL", "TRANSFER_OUT");
    private static final List<String> RULES =
            List.of(FraudStreamsTopology.RULE_RAPID, FraudStreamsTopology.RULE_CUMULATIVE);

    private final FraudProperties properties;
    private final Predicate<FraudDetection> sink;
    private final String storeName;
    private final long retentionMillis;

    private KeyValueStore<String, String> store;
    private long latestSeen;

    FraudRulesProcessor(
            FraudProperties properties,
            Predicate<FraudDetection> sink,
            String storeName,
            Duration grace) {
        this.properties = properties;
        this.sink = sink;
        this.storeName = storeName;
        var rapid = properties.rapidSuccession().window();
        var cumulative = properties.cumulativeAmount().window();
        var largest = rapid.compareTo(cumulative) > 0 ? rapid : cumulative;
        this.retentionMillis = largest.plus(grace).toMillis();
    }

    @Override
    public void init(ProcessorContext<Void, Void> context) {
        store = context.getStateStore(storeName);
        context.schedule(
                PURGE_INTERVAL,
                PunctuationType.WALL_CLOCK_TIME,
                timestamp ->
                        CustomerOperationStore.purgeAllBefore(store, latestSeen - retentionMillis));
    }

    @Override
    public void process(Record<String, Operation> record) {
        var operation = record.value();
        long instant = operation.occurredAtMillis();
        latestSeen = Math.max(latestSeen, instant);

        var history = new CustomerOperationStore(store, operation.customerId());
        long latest = Math.max(instant, history.findLatestInstant(MAX_INSTANT));
        history.purgeBefore(latest - retentionMillis, RULES);

        boolean counted =
                MONEY_OUT.contains(operation.kind()) && "EUR".equals(operation.currency());
        history.addOperation(
                instant,
                operation.eventId(),
                counted ? new BigDecimal(operation.amount()) : BigDecimal.ZERO);

        evaluateRapidSuccession(history, operation.customerId(), instant);
        if (counted) {
            evaluateCumulativeAmount(history, operation.customerId(), instant, latest);
        }
    }

    /** Au moins {@code count} opérations dans une fenêtre contenant {@code instant}. */
    private void evaluateRapidSuccession(
            CustomerOperationStore history, String customerId, long instant) {
        var duration = properties.rapidSuccession().window();
        long window = duration.toMillis();
        int threshold = properties.rapidSuccession().count();
        var rule = FraudStreamsTopology.RULE_RAPID;
        if (history.hasAlert(rule, instant - window + 1, instant + window - 1)) {
            return;
        }
        var recent = new ArrayDeque<Long>();
        long detectedAt = -1;
        // Sous le seuil, l'intervalle compte au plus deux fois le seuil : le parcours est borné
        try (var entries = history.openOperations(instant - window, instant + window)) {
            while (detectedAt < 0 && entries.hasNext()) {
                long current = CustomerOperationStore.readInstant(entries.next().key);
                recent.addLast(current);
                while (current - recent.getFirst() > window) {
                    recent.removeFirst();
                }
                if (recent.size() >= threshold) {
                    detectedAt = current;
                }
            }
        }
        if (detectedAt >= 0) {
            var description =
                    threshold
                            + " opérations (dépôt, retrait ou virement) du même client en moins de "
                            + FraudStreamsTopology.describeWindow(duration)
                            + ".";
            emit(history, customerId, rule, "MEDIUM", description, detectedAt, duration);
        }
    }

    /** Retraits et virements EUR au-delà du plafond dans une fenêtre contenant {@code instant}. */
    private void evaluateCumulativeAmount(
            CustomerOperationStore history, String customerId, long instant, long latest) {
        var duration = properties.cumulativeAmount().window();
        long window = duration.toMillis();
        var rule = FraudStreamsTopology.RULE_CUMULATIVE;
        if (history.hasAlert(rule, instant - window + 1, instant + window - 1)) {
            return;
        }
        long end = findExceedingEnd(history, instant, Math.min(instant + window, latest));
        if (end >= 0) {
            var description =
                    "Retraits et virements du même client supérieurs à "
                            + properties.cumulativeAmount().limit().setScale(2).toPlainString()
                            + " EUR sur "
                            + FraudStreamsTopology.describeWindow(duration)
                            + ".";
            long detectedAt = history.findLatestInstant(end);
            emit(history, customerId, rule, "HIGH", description, detectedAt, duration);
        }
    }

    /**
     * Première fin de fenêtre de {@code [low, high]} dont le cumul dépasse le plafond, ou -1. Les
     * montants sont positifs : si le cumul de l'intervalle entier reste sous le plafond, aucune de
     * ses fenêtres ne le dépasse, ce qui évite de les examiner une à une. Dans l'ordre normal
     * d'arrivée, {@code low == high} : une seule somme.
     */
    private long findExceedingEnd(CustomerOperationStore history, long low, long high) {
        long window = properties.cumulativeAmount().window().toMillis();
        var limit = properties.cumulativeAmount().limit();
        if (history.sumAmounts(low - window, high).compareTo(limit) <= 0) {
            return -1;
        }
        if (history.sumAmounts(low - window, low).compareTo(limit) > 0) {
            return low;
        }
        if (low >= high) {
            return -1;
        }
        long middle = low + (high - low) / 2;
        long found = findExceedingEnd(history, low, middle);
        return found >= 0 ? found : findExceedingEnd(history, middle + 1, high);
    }

    private void emit(
            CustomerOperationStore history,
            String customerId,
            String rule,
            String severity,
            String description,
            long detectedAt,
            Duration window) {
        var detection =
                new FraudDetection(
                        UUID.fromString(customerId),
                        rule,
                        severity,
                        description,
                        Instant.ofEpochMilli(detectedAt),
                        window);
        // Une détection écartée (trop ancienne) ne doit pas masquer une fraude récente
        if (sink.test(detection)) {
            history.markAlert(rule, detectedAt);
        }
    }
}
