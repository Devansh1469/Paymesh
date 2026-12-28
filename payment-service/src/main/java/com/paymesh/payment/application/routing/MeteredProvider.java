package com.paymesh.payment.application.routing;

import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Decorator that measures every real call to a provider: how long it took and how it ended.
 * It wraps the adapter directly, so a call refused by a circuit breaker (which never reaches the
 * provider) is not counted here; the breaker reports those itself.
 */
public final class MeteredProvider implements PaymentProvider {

    private final PaymentProvider delegate;
    private final Timer latency;
    private final Counter approved;
    private final Counter declined;
    private final Counter unavailable;

    public MeteredProvider(PaymentProvider delegate, MeterRegistry registry) {
        this.delegate = delegate;
        String provider = delegate.name();
        // Registered up front, so every series exists (at zero) before the first call. rate() and alerts need that.
        this.latency = Timer.builder("paymesh.provider.latency")
                .description("Time spent in one call to a payment provider")
                .tag("provider", provider)
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofMillis(10))
                .maximumExpectedValue(Duration.ofSeconds(10))
                .register(registry);
        this.approved = calls(registry, provider, "approved");
        this.declined = calls(registry, provider, "declined");
        this.unavailable = calls(registry, provider, "unavailable");
    }

    private static Counter calls(MeterRegistry registry, String provider, String outcome) {
        return Counter.builder("paymesh.provider.calls")
                .description("Calls to a payment provider, by how they ended")
                .tag("provider", provider)
                .tag("outcome", outcome)
                .register(registry);
    }

    @Override
    public String name() {
        return delegate.name();
    }

    @Override
    public boolean isAvailable() {
        return delegate.isAvailable();
    }

    @Override
    public ChargeOutcome charge(ChargeRequest request) {
        long startedAt = System.nanoTime();
        ChargeOutcome outcome;
        try {
            outcome = delegate.charge(request);
        } catch (RuntimeException e) {
            observe(startedAt, unavailable); // the contract says providers do not throw; if one does, it counts against it
            throw e;
        }
        observe(startedAt, switch (outcome) {
            case ChargeOutcome.Approved ignored -> approved;
            case ChargeOutcome.Declined ignored -> declined;
            case ChargeOutcome.Unavailable ignored -> unavailable;
        });
        return outcome;
    }

    private void observe(long startedAt, Counter outcome) {
        latency.record(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS);
        outcome.increment();
    }
}