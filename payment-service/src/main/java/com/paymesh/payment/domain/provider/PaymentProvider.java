package com.paymesh.payment.domain.provider;

/**
 * Port to a payment service provider (strategy). Simulated and real PSPs implement it, so the
 * orchestrator never knows which kind it is talking to.
 *
 * <p>Implementations must not throw for expected failures (declines, timeouts, 5xx): those are
 * returned as an outcome.
 */
public interface PaymentProvider {

    String name();

    ChargeOutcome charge(ChargeRequest request);

    /**
     * Gives money back for an earlier charge, at this provider. The default is a permanent refusal,
     * so a provider that cannot refund fails the refund loudly instead of being retried for ever.
     * Every decorator must delegate this method: a decorator that forgets would silently turn
     * every refund into this refusal, which each decorator's tests guard against.
     */
    default RefundOutcome refund(RefundRequest request) {
        return new RefundOutcome.Rejected("refunds are not supported by provider " + name());
    }

    /**
     * Whether the provider currently accepts calls. Always true for a plain adapter; decorators
     * such as a circuit breaker can say no, so routing can skip the provider instead of
     * spending a failed attempt on it.
     */
    default boolean isAvailable() {
        return true;
    }
}