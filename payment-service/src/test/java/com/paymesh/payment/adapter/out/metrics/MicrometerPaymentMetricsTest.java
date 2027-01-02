package com.paymesh.payment.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.payment.domain.PaymentStatus;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class MicrometerPaymentMetricsTest {

    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerPaymentMetrics metrics = new MicrometerPaymentMetrics(registry);

    private double completed(String status) {
        return registry.get("paymesh.payments.completed").tag("status", status).counter().count();
    }

    @Test
    void bothSeriesExistFromTheStart() {
        assertThat(completed("succeeded")).isZero();
        assertThat(completed("failed")).isZero();
    }

    @Test
    void countsPaymentsByOutcome() {
        metrics.completed(PaymentStatus.SUCCEEDED, 1);
        metrics.completed(PaymentStatus.SUCCEEDED, 2);
        metrics.completed(PaymentStatus.FAILED, 3);

        assertThat(completed("succeeded")).isEqualTo(2);
        assertThat(completed("failed")).isEqualTo(1);
    }

    @Test
    void recordsHowManyAttemptsEachPaymentNeeded() {
        metrics.completed(PaymentStatus.SUCCEEDED, 1);
        metrics.completed(PaymentStatus.SUCCEEDED, 3);

        var attempts = registry.get("paymesh.payment.attempts").summary();
        assertThat(attempts.count()).isEqualTo(2);
        assertThat(attempts.totalAmount()).isEqualTo(4);
    }

    @Test
    void countsRecoveredPaymentsByOutcomeAndTheSeriesExistFromTheStart() {
        assertThat(registry.get("paymesh.payments.recovered").tag("status", "succeeded").counter().count()).isZero();

        metrics.recovered(PaymentStatus.SUCCEEDED);
        metrics.recovered(PaymentStatus.FAILED);
        metrics.recovered(PaymentStatus.FAILED);

        assertThat(registry.get("paymesh.payments.recovered").tag("status", "succeeded").counter().count()).isEqualTo(1);
        assertThat(registry.get("paymesh.payments.recovered").tag("status", "failed").counter().count()).isEqualTo(2);
    }
}