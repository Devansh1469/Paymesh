package com.paymesh.payment.domain.provider;

/**
 * Port to a payment service provider (strategy). Simulated and real PSPs implement it, so the
 * orchestrator never knows which kind it is talking to. Refunds join this interface in Phase 3.
 *
 * <p>Implementations must not throw for expected failures (declines, timeouts, 5xx): those are
 * returned as a {@link ChargeOutcome}.
 */
public interface PaymentProvider {

    String name();

    ChargeOutcome charge(ChargeRequest request);

    /**
     * Whether the provider currently accepts calls. Always true for a plain adapter; decorators
     * such as a circuit breaker can say no, so routing can skip the provider instead of
     * spending a failed attempt on it.
     */
    default boolean isAvailable() {
        return true;
    }
}