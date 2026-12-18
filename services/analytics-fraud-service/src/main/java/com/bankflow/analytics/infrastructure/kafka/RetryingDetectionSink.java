package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.model.FraudDetection;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Réessaie l'enregistrement d'une détection quand la base est indisponible, avec une attente qui
 * double (1 s à 30 s) jusqu'à 91 s écoulées, durée des essais comprise, sous le {@code
 * max.poll.interval.ms} de Kafka Streams (5 minutes). Ensuite l'erreur remonte : le thread Streams
 * est remplacé et rejoue le message.
 */
class RetryingDetectionSink implements Consumer<FraudDetection> {

    private static final Logger log = LoggerFactory.getLogger(RetryingDetectionSink.class);
    private static final long INITIAL_DELAY_MILLIS = 1_000L;
    private static final long MAX_DELAY_MILLIS = 30_000L;
    static final Duration MAX_TOTAL_WAIT = Duration.ofSeconds(91);

    private final Consumer<FraudDetection> delegate;
    private final Sleeper sleeper;
    private final LongSupplier nanoTime;

    RetryingDetectionSink(Consumer<FraudDetection> delegate) {
        this(delegate, Thread::sleep, System::nanoTime);
    }

    RetryingDetectionSink(
            Consumer<FraudDetection> delegate, Sleeper sleeper, LongSupplier nanoTime) {
        this.delegate = delegate;
        this.sleeper = sleeper;
        this.nanoTime = nanoTime;
    }

    @Override
    public void accept(FraudDetection detection) {
        long delay = INITIAL_DELAY_MILLIS;
        long deadline = nanoTime.getAsLong() + MAX_TOTAL_WAIT.toNanos();
        while (true) {
            try {
                delegate.accept(detection);
                return;
            } catch (RuntimeException exception) {
                long remaining = Duration.ofNanos(deadline - nanoTime.getAsLong()).toMillis();
                if (remaining <= 0) {
                    throw exception;
                }
                long pause = Math.min(delay, remaining);
                log.warn(
                        "Détection non enregistrée ({}), nouvel essai dans {} ms",
                        exception.getClass().getName(),
                        pause);
                try {
                    sleeper.sleep(pause);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw exception;
                }
                delay = Math.min(delay * 2, MAX_DELAY_MILLIS);
            }
        }
    }

    /** Attente, remplaçable dans les tests. */
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }
}
