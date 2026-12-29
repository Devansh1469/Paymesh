package com.paymesh.payment.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.domain.refund.RefundStatus;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class MicrometerRefundMetricsTest {

    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerRefundMetrics metrics = new MicrometerRefundMetrics(registry);

    private double completed(String status) {
        return registry.get("paymesh.refunds.completed").tag("status", status).counter().count();
    }

    @Test
    void bothSeriesExistFromTheStart() {
        assertThat(completed("succeeded")).isZero();
        assertThat(completed("failed")).isZero();
    }

    @Test
    void countsRefundsByOutcome() {
        metrics.completed(RefundStatus.SUCCEEDED);
        metrics.completed(RefundStatus.SUCCEEDED);
        metrics.completed(RefundStatus.FAILED);

        assertThat(completed("succeeded")).isEqualTo(2);
        assertThat(completed("failed")).isEqualTo(1);
    }

    @Test
    void aPendingRefundHasNotCompletedAndIsAMistakeToReport() {
        assertThatThrownBy(() -> metrics.completed(RefundStatus.PENDING)).isInstanceOf(IllegalArgumentException.class);
    }
}