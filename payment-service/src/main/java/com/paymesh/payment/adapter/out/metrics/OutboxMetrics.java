package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.ledger.OutboxStats;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.ToDoubleFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Publishes how many captures are waiting for the ledger, and for how long. The numbers come
 * from the database and are cached for a few seconds, so a scrape never turns into a query
 * storm. If the database cannot be read the gauges report NaN (a gap on the graph), never 0:
 * "I could not look" must not read as "nothing is waiting".
 */
@Component
class OutboxMetrics implements MeterBinder {

    private static final Logger log = LoggerFactory.getLogger(OutboxMetrics.class);
    private static final Duration CACHE_FOR = Duration.ofSeconds(5);

    private record Cached(OutboxStats stats, Instant expiresAt) {}

    private final LedgerOutboxRepository outbox;
    private final Clock clock;
    private volatile Cached cached;

    OutboxMetrics(LedgerOutboxRepository outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("paymesh.outbox.pending", this, m -> m.read(OutboxStats::pending))
                .description("Captures queued for the ledger and not yet delivered")
                .register(registry);
        Gauge.builder("paymesh.outbox.dead", this, m -> m.read(OutboxStats::dead))
                .description("Captures the ledger transport refused for good; they need a person")
                .register(registry);
        Gauge.builder("paymesh.outbox.oldest.pending.age", this, m -> m.read(this::oldestPendingAgeSeconds))
                .description("How long the longest-waiting capture has been queued")
                .baseUnit("seconds")
                .register(registry);
    }

    private double oldestPendingAgeSeconds(OutboxStats stats) {
        return stats.oldestPending() == null ? 0 : Duration.between(stats.oldestPending(), clock.instant()).toSeconds();
    }

    private double read(ToDoubleFunction<OutboxStats> extractor) {
        OutboxStats stats = current();
        return stats == null ? Double.NaN : extractor.applyAsDouble(stats);
    }

    private OutboxStats current() {
        Cached current = cached;
        Instant now = clock.instant();
        if (current != null && now.isBefore(current.expiresAt())) {
            return current.stats();
        }
        try {
            OutboxStats fresh = outbox.stats();
            cached = new Cached(fresh, now.plus(CACHE_FOR));
            return fresh;
        } catch (RuntimeException e) {
            log.warn("could not read outbox statistics: {}", e.toString());
            return null;
        }
    }
}