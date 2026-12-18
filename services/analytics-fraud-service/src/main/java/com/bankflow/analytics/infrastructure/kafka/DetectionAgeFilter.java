package com.bankflow.analytics.infrastructure.kafka;

import com.bankflow.analytics.application.fraud.model.FraudDetection;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Puits des détections : ignore sans alerte ni événement une détection dont l'instant est plus
 * ancien que {@code maintenant - maxAge}. Un nouveau groupe Streams relit les 30 jours de topics ;
 * sans ce filtre, de vieilles opérations créeraient des alertes. Les rejets sont comptés et
 * journalisés de façon agrégée (une ligne par minute au plus).
 */
class DetectionAgeFilter implements Predicate<FraudDetection> {

    private static final Logger log = LoggerFactory.getLogger(DetectionAgeFilter.class);
    private static final long LOG_INTERVAL_MILLIS = 60_000L;

    private final Consumer<FraudDetection> delegate;
    private final Duration maxAge;
    private final Clock clock;
    private final Counter skipped;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong lastLog = new AtomicLong();

    DetectionAgeFilter(
            Consumer<FraudDetection> delegate,
            Duration maxAge,
            Clock clock,
            MeterRegistry registry) {
        this.delegate = delegate;
        this.maxAge = maxAge;
        this.clock = clock;
        this.skipped =
                Counter.builder("bankflow.fraud.detections.skipped")
                        .description("Détections ignorées car trop anciennes")
                        .tag("reason", "too_old")
                        .register(registry);
    }

    @Override
    public boolean test(FraudDetection detection) {
        var now = clock.millis();
        if (detection.detectedAt().toEpochMilli() < now - maxAge.toMillis()) {
            skipped.increment();
            pending.incrementAndGet();
            var last = lastLog.get();
            if (now - last >= LOG_INTERVAL_MILLIS && lastLog.compareAndSet(last, now)) {
                log.info(
                        "{} détection(s) de fraude ignorée(s) car plus anciennes que {}",
                        pending.getAndSet(0),
                        maxAge);
            }
            return false;
        }
        delegate.accept(detection);
        return true;
    }
}
