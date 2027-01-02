package com.paymesh.payment.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class MicrometerSettlementMetricsTest {

    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerSettlementMetrics metrics = new MicrometerSettlementMetrics(registry);

    private double count(String result) {
        return registry.get("paymesh.settlement.files").tag("result", result).counter().count();
    }

    @Test
    void everySeriesExistsFromTheStart() {
        assertThat(count("imported")).isZero();
        assertThat(count("duplicate")).isZero();
        assertThat(count("rejected")).isZero();
    }

    @Test
    void countsEachResultSeparately() {
        metrics.imported();
        metrics.duplicate();
        metrics.duplicate();
        metrics.rejected();

        assertThat(count("imported")).isEqualTo(1);
        assertThat(count("duplicate")).isEqualTo(2);
        assertThat(count("rejected")).isEqualTo(1);
    }
}