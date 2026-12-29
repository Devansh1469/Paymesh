package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.domain.refund.RefundRepository;
import com.paymesh.payment.domain.refund.RefundStats;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.util.function.ToDoubleFunction;
import org.springframework.stereotype.Component;

/** Publishes how many refunds are waiting on a provider, and for how long. A stuck refund is a customer waiting for money. */
@Component
class RefundQueueMetrics implements MeterBinder {

    private final CachedStats<RefundStats> stats;
    private final Clock clock;

    RefundQueueMetrics(RefundRepository refunds, Clock clock) {
        this.stats = new CachedStats<>("refund queue statistics", refunds::stats, clock, Duration.ofSeconds(5));
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("paymesh.refunds.pending", this, m -> m.read(RefundStats::pending))
                .description("Refunds still waiting for their provider")
                .register(registry);
        Gauge.builder("paymesh.refunds.oldest.pending.age", this, m -> m.read(this::oldestPendingAgeSeconds))
                .description("How long the longest-waiting refund has been pending")
                .baseUnit("seconds")
                .register(registry);
    }

    private double oldestPendingAgeSeconds(RefundStats current) {
        return current.oldestPending() == null ? 0 : Duration.between(current.oldestPending(), clock.instant()).toSeconds();
    }

    private double read(ToDoubleFunction<RefundStats> extractor) {
        RefundStats current = stats.get();
        return current == null ? Double.NaN : extractor.applyAsDouble(current);
    }
}