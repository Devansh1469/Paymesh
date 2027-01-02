package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.application.reconciliation.SettlementMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
class MicrometerSettlementMetrics implements SettlementMetrics {

    private final Counter imported;
    private final Counter duplicate;
    private final Counter rejected;

    MicrometerSettlementMetrics(MeterRegistry registry) {
        this.imported = counter(registry, "imported");
        this.duplicate = counter(registry, "duplicate");
        this.rejected = counter(registry, "rejected");
    }

    private static Counter counter(MeterRegistry registry, String result) {
        // Registered up front, so the series exists (at zero) before the first file. rate() and alerts need that.
        return Counter.builder("paymesh.settlement.files")
                .description("Provider settlement files received, by what became of them")
                .tag("result", result)
                .register(registry);
    }

    @Override
    public void imported() {
        imported.increment();
    }

    @Override
    public void duplicate() {
        duplicate.increment();
    }

    @Override
    public void rejected() {
        rejected.increment();
    }
}