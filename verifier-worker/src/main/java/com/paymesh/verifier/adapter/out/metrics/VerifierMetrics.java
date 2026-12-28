package com.paymesh.verifier.adapter.out.metrics;

import com.paymesh.verifier.application.VerificationListener;
import com.paymesh.verifier.domain.Check;
import com.paymesh.verifier.domain.CheckResult;
import com.paymesh.verifier.domain.Status;
import com.paymesh.verifier.domain.VerificationReport;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Publishes the verifier's findings as gauges, so a dashboard and an alert can read them. */
public final class VerifierMetrics implements VerificationListener {

    private final MeterRegistry registry;
    // Held in fields because a gauge only keeps a weak reference to the object it reads.
    private final AtomicInteger status = new AtomicInteger(-1);
    private final AtomicLong lastRunEpochSeconds = new AtomicLong();
    private final AtomicLong lastDurationMillis = new AtomicLong();
    private final Map<Check, AtomicLong> violations = new EnumMap<>(Check.class);

    public VerifierMetrics(MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("paymesh.verifier.status", status, AtomicInteger::get)
                .description("1 = every invariant holds, 0 = a violation was found, -1 = unknown (not run yet, or a check could not run)")
                .register(registry);
        Gauge.builder("paymesh.verifier.last.run.timestamp.seconds", lastRunEpochSeconds, AtomicLong::get)
                .description("When the last verification finished, in epoch seconds")
                .register(registry);
        Gauge.builder("paymesh.verifier.last.run.duration.millis", lastDurationMillis, AtomicLong::get)
                .description("How long the last verification took")
                .register(registry);
        for (Check check : Check.values()) {
            AtomicLong count = new AtomicLong();
            violations.put(check, count);
            Gauge.builder("paymesh.verifier.violations", count, AtomicLong::get)
                    .description("Violations found by one check in the last run")
                    .tag("check", check.name())
                    .register(registry);
        }
    }

    @Override
    public void onReport(VerificationReport report) {
        status.set(switch (report.status()) {
            case PASS -> 1;
            case FAIL -> 0;
            case ERROR -> -1;
        });
        for (CheckResult result : report.results()) {
            // A check that could not run found nothing, and the overall status already says so.
            violations.get(result.check()).set(result.status() == Status.ERROR ? 0 : result.violations());
        }
        lastRunEpochSeconds.set(report.startedAt().plus(report.duration()).getEpochSecond());
        lastDurationMillis.set(report.duration().toMillis());
        Counter.builder("paymesh.verifier.runs")
                .description("Verification runs, by overall result")
                .tag("result", report.status().name().toLowerCase())
                .register(registry)
                .increment();
    }
}