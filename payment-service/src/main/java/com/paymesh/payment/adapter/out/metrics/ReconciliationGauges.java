package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.domain.reconciliation.BreakRepository;
import com.paymesh.payment.domain.reconciliation.BreakRepository.BreakStats;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.util.function.ToDoubleFunction;
import org.springframework.stereotype.Component;

/** Open breaks, how long the oldest has been open, and when reconciliation last ran (silence is itself a finding). */
@Component
class ReconciliationGauges implements MeterBinder {

    private final CachedStats<BreakStats> stats;
    private final Clock clock;

    ReconciliationGauges(BreakRepository breaks, Clock clock) {
        this.stats = new CachedStats<>("reconciliation statistics", breaks::stats, clock, Duration.ofSeconds(10));
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("paymesh.reconciliation.breaks.open", this, m -> m.read(s -> s.open()))
                .description("Reconciliation breaks waiting for a person").register(registry);
        Gauge.builder("paymesh.reconciliation.oldest.open.break.age", this,
                        m -> m.read(s -> s.oldestOpen() == null ? 0 : Duration.between(s.oldestOpen(), clock.instant()).toSeconds()))
                .description("How long the oldest open break has been open").baseUnit("seconds").register(registry);
        // NaN before the first run, so a fresh install does not look like a stale one.
        Gauge.builder("paymesh.reconciliation.last.run.timestamp", this,
                        m -> m.read(s -> s.lastRunAt() == null ? Double.NaN : s.lastRunAt().getEpochSecond()))
                .description("When reconciliation last completed").baseUnit("seconds").register(registry);
    }

    private double read(ToDoubleFunction<BreakStats> extractor) {
        BreakStats current = stats.get();
        return current == null ? Double.NaN : extractor.applyAsDouble(current);
    }
}