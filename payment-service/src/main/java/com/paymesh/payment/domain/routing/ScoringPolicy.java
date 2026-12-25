package com.paymesh.payment.domain.routing;

public record ScoringPolicy(
        int minSamples, double availabilityExponent, double latencyReferenceMillis, double minScore) {

    public ScoringPolicy {
        if (minSamples < 1) {
            throw new IllegalArgumentException("minSamples must be at least 1");
        }
        if (availabilityExponent <= 0 || latencyReferenceMillis <= 0) {
            throw new IllegalArgumentException("availabilityExponent and latencyReferenceMillis must be positive");
        }
        if (minScore <= 0 || minScore > 1) {
            throw new IllegalArgumentException("minScore must be in (0, 1]");
        }
    }
}