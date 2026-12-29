package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.application.RefundMetrics;
import com.paymesh.payment.domain.refund.RefundStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
class MicrometerRefundMetrics implements RefundMetrics {

    private final Counter succeeded;
    private final Counter failed;

    MicrometerRefundMetrics(MeterRegistry registry) {
        this.succeeded = completed(registry, "succeeded");
        this.failed = completed(registry, "failed");
    }

    private static Counter completed(MeterRegistry registry, String status) {
        // Registered up front, so the series exists (at zero) before the first refund. rate() and alerts need that.
        return Counter.builder("paymesh.refunds.completed")
                .description("Refunds that reached a final state, by outcome")
                .tag("status", status)
                .register(registry);
    }

    @Override
    public void completed(RefundStatus status) {
        switch (status) {
            case SUCCEEDED -> succeeded.increment();
            case FAILED -> failed.increment();
            case PENDING -> throw new IllegalArgumentException("a pending refund has not completed");
        }
    }
}