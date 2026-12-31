package com.paymesh.payment.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class MicrometerWebhookMetricsTest {

    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerWebhookMetrics metrics = new MicrometerWebhookMetrics(registry);

    private double count(String outcome) {
        return registry.get("paymesh.webhooks.deliveries").tag("outcome", outcome).counter().count();
    }

    @Test
    void everySeriesExistsFromTheStart() {
        assertThat(count("delivered")).isZero();
        assertThat(count("retry")).isZero();
        assertThat(count("dead")).isZero();
    }

    @Test
    void countsEachOutcomeSeparately() {
        metrics.delivered();
        metrics.delivered();
        metrics.retrying();
        metrics.deadLettered();

        assertThat(count("delivered")).isEqualTo(2);
        assertThat(count("retry")).isEqualTo(1);
        assertThat(count("dead")).isEqualTo(1);
    }
}