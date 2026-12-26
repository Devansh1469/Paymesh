package com.paymesh.payment.application.routing;

import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decorator that stops calling a provider once most of its recent calls have failed, and
 * probes it again after a pause. The breaker is driven by hand instead of through Resilience4j's
 * supplier wrappers, because providers report failure as a returned outcome, not an exception.
 */

public final class CircuitBreakingProvider implements PaymentProvider {

    private static final Logger log = LoggerFactory.getLogger(CircuitBreakingProvider.class);

    /** One is created per failed call, so it carries a message and no stack trace. */
    private static final class ProviderUnavailable extends RuntimeException {
        ProviderUnavailable(String message) {
            super(message, null, false, false);
        }
    }

    private final PaymentProvider delegate;
    private final CircuitBreaker breaker;

    public CircuitBreakingProvider(PaymentProvider delegate, CircuitBreaker breaker) {
        this.delegate = delegate;
        this.breaker = breaker;
        breaker.getEventPublisher().onStateTransition(event -> {
            if (event.getStateTransition().getToState() == CircuitBreaker.State.OPEN) {
                log.warn("circuit for provider {}: {}", event.getCircuitBreakerName(), event.getStateTransition());
            } else {
                log.info("circuit for provider {}: {}", event.getCircuitBreakerName(), event.getStateTransition());
            }
        });
    }

    @Override
    public String name() {
        return delegate.name();
    }

    /** An open circuit is skipped by routing. Half-open stays available so that probes can happen. */
    @Override
    public boolean isAvailable() {
        CircuitBreaker.State state = breaker.getState();
        return state != CircuitBreaker.State.OPEN
                && state != CircuitBreaker.State.FORCED_OPEN
                && delegate.isAvailable();
    }

    @Override
    public ChargeOutcome charge(ChargeRequest request) {
        // Routing normally keeps callers away from an open circuit. This catches the race where
        // the circuit opens, or the half-open probes run out, between choosing and calling.
        if (!breaker.tryAcquirePermission()) {
            return new ChargeOutcome.Unavailable("circuit open");
        }
        long startedAt = System.nanoTime();
        ChargeOutcome outcome;
        try {
            outcome = delegate.charge(request);
        } catch (Throwable t) {
            // A permit was taken, so the breaker must always hear how the call ended.
            breaker.onError(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS, t);
            throw t;
        }
        long elapsed = System.nanoTime() - startedAt;
        if (outcome instanceof ChargeOutcome.Unavailable unavailable) {
            breaker.onError(elapsed, TimeUnit.NANOSECONDS, new ProviderUnavailable(unavailable.reason()));
        } else {
            breaker.onSuccess(elapsed, TimeUnit.NANOSECONDS);
        }
        return outcome;
    }
}