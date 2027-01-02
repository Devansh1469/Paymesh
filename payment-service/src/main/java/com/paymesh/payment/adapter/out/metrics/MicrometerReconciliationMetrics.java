package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.application.reconciliation.ReconciliationMetrics;
import com.paymesh.payment.domain.reconciliation.ResolutionAction;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class MicrometerReconciliationMetrics implements ReconciliationMetrics {

    private final Counter completed;
    private final Counter ledgerUnchecked;
    private final Counter failed;
    private final Map<ResolutionAction, Counter> resolutions = new EnumMap<>(ResolutionAction.class);

    MicrometerReconciliationMetrics(MeterRegistry registry) {
        // Registered up front, so every series exists (at zero) before its first event. rate() and alerts need that.
        this.completed = run(registry, "completed");
        this.ledgerUnchecked = run(registry, "ledger_unchecked");
        this.failed = run(registry, "failed");
        for (ResolutionAction action : ResolutionAction.values()) {
            resolutions.put(action, Counter.builder("paymesh.reconciliation.resolutions")
                    .description("Operator actions on reconciliation breaks")
                    .tag("action", action.name().toLowerCase())
                    .register(registry));
        }
    }

    private static Counter run(MeterRegistry registry, String result) {
        return Counter.builder("paymesh.reconciliation.runs")
                .description("Reconciliation runs, by result")
                .tag("result", result)
                .register(registry);
    }

    @Override
    public void runCompleted(boolean ledgerChecked) {
        (ledgerChecked ? completed : ledgerUnchecked).increment();
    }

    @Override
    public void runFailed() {
        failed.increment();
    }

    @Override
    public void resolved(ResolutionAction action) {
        resolutions.get(action).increment();
    }
}