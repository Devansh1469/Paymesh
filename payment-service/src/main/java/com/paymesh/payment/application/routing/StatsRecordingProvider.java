package com.paymesh.payment.application.routing;

import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decorator that feeds every real call's outcome and latency into the statistics store.
 * It must wrap the provider directly, so that calls refused before reaching the PSP (by a
 * circuit breaker, later) are not mistaken for provider failures.
 */
public final class StatsRecordingProvider implements PaymentProvider {

    private static final Logger log = LoggerFactory.getLogger(StatsRecordingProvider.class);

    private final PaymentProvider delegate;
    private final ProviderStatsStore stats;
    private final CooldownGate gate;

    public StatsRecordingProvider(PaymentProvider delegate, ProviderStatsStore stats, CooldownGate gate) {
        this.delegate = delegate;
        this.stats = stats;
        this.gate = gate;
    }

    @Override
    public String name() {
        return delegate.name();
    }

    @Override
    public boolean isAvailable() {
        return delegate.isAvailable();
    }

        /** A refund is not a routing decision, so it is not part of the charge statistics. */
    @Override
    public RefundOutcome refund(RefundRequest request) {
        return delegate.refund(request);
    }

    @Override
    public ChargeOutcome charge(ChargeRequest request) {
        long startedAt = System.nanoTime();
        ChargeOutcome outcome;
        try {
            outcome = delegate.charge(request);
        } catch (RuntimeException e) {
            // The contract says providers do not throw. If one does, it still counts against it.
            record(false, startedAt);
            throw e;
        }
        // Declines count as answered: the provider worked, the issuer said no.
        record(!(outcome instanceof ChargeOutcome.Unavailable), startedAt);
        return outcome;
    }

    /** Recording must never fail or delay a payment, so every Redis problem is absorbed here. */
    private void record(boolean answered, long startedAt) {
        if (!gate.allowed()) {
            return;
        }
        try {
            stats.record(delegate.name(), answered, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
            gate.recordSuccess();
        } catch (RuntimeException e) {
            gate.recordFailure();
            log.warn("routing statistics unavailable, skipping them for a while: {}", e.toString());
        }
    }
}