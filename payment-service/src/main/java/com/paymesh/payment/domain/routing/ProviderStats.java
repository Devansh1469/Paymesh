package com.paymesh.payment.domain.routing;

/**
 * What a provider did over a time window. "Answered" counts approvals and declines alike: a
 * decline is the provider working correctly. Only unavailability counts against it.
 */
public record ProviderStats(long answered, long unavailable, long latencyMillisSum) {

    public static final ProviderStats EMPTY = new ProviderStats(0, 0, 0);

    public ProviderStats {
        if (answered < 0 || unavailable < 0 || latencyMillisSum < 0) {
            throw new IllegalArgumentException("stats cannot be negative");
        }
    }

    public long calls() {
        return answered + unavailable;
    }

    public double availability() {
        return calls() == 0 ? 1.0 : (double) answered / calls();
    }

    /** Includes unavailable calls on purpose: a timeout is the slowest answer a provider can give. */
    public double averageLatencyMillis() {
        return calls() == 0 ? 0.0 : (double) latencyMillisSum / calls();
    }

    public ProviderStats plus(ProviderStats other) {
        return new ProviderStats(
                answered + other.answered, unavailable + other.unavailable, latencyMillisSum + other.latencyMillisSum);
    }
}