package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.ledger.OutboxStats;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.util.function.ToDoubleFunction;
import org.springframework.stereotype.Component;

/** Publishes how many events are waiting for the ledger (captures and refunds), and for how long. */
@Component
class OutboxMetrics implements MeterBinder {

    private final CachedStats<OutboxStats> stats;
    private final Clock clock;

    OutboxMetrics(LedgerOutboxRepository outbox, Clock clock) {
        this.stats = new CachedStats<>("outbox statistics", outbox::stats, clock, Duration.ofSeconds(5));
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("paymesh.outbox.pending", this, m -> m.read(OutboxStats::pending))
                .description("Events queued for the ledger and not yet delivered")
                .register(registry);
        Gauge.builder("paymesh.outbox.dead", this, m -> m.read(OutboxStats::dead))
                .description("Events the ledger transport refused for good; they need a person")
                .register(registry);
        Gauge.builder("paymesh.outbox.oldest.pending.age", this, m -> m.read(this::oldestPendingAgeSeconds))
                .description("How long the longest-waiting event has been queued")
                .baseUnit("seconds")
                .register(registry);
    }

    private double oldestPendingAgeSeconds(OutboxStats current) {
        return current.oldestPending() == null ? 0 : Duration.between(current.oldestPending(), clock.instant()).toSeconds();
    }

    private double read(ToDoubleFunction<OutboxStats> extractor) {
        OutboxStats current = stats.get();
        return current == null ? Double.NaN : extractor.applyAsDouble(current);
    }
}