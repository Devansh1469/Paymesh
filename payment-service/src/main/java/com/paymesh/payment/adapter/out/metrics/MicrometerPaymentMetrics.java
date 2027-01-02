package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.application.PaymentMetrics;
import com.paymesh.payment.domain.PaymentStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
class MicrometerPaymentMetrics implements PaymentMetrics {

    private final Counter succeeded;
    private final Counter failed;
    private final DistributionSummary attempts;
    private final Counter recoveredSucceeded;
    private final Counter recoveredFailed;

    MicrometerPaymentMetrics(MeterRegistry registry) {
        this.succeeded = completed(registry, "succeeded");
        this.failed = completed(registry, "failed");
        this.attempts = DistributionSummary.builder("paymesh.payment.attempts")
                .description("Provider attempts needed per completed payment; above 1 means failover")
                .register(registry);
        this.recoveredSucceeded = recovered(registry, "succeeded");
        this.recoveredFailed = recovered(registry, "failed");
    }

    private static Counter completed(MeterRegistry registry, String status) {
        return Counter.builder("paymesh.payments.completed")
                .description("Payments that reached a final state, by outcome")
                .tag("status", status)
                .register(registry);
    }

        private static Counter recovered(MeterRegistry registry, String status) {
        return Counter.builder("paymesh.payments.recovered")
                .description("Payments a crash left PROCESSING, settled later by the recovery sweeper")
                .tag("status", status)
                .register(registry);
    }

    @Override
    public void recovered(PaymentStatus status) {
        (status == PaymentStatus.SUCCEEDED ? recoveredSucceeded : recoveredFailed).increment();
    }

    @Override
    public void completed(PaymentStatus status, int attemptCount) {
        (status == PaymentStatus.SUCCEEDED ? succeeded : failed).increment();
        attempts.record(attemptCount);
    }
}