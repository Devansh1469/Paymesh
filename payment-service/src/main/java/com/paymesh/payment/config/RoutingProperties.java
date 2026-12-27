package com.paymesh.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.routing")
public record RoutingProperties(
        Strategy strategy,
        int minSamples,
        double availabilityExponent,
        double latencyReferenceMillis,
        double minScore,
        Duration redisCooldown,
        Duration rulesRefresh,
        Circuit circuit) {

    public enum Strategy {
        /** Providers in the configured order. The baseline that adaptive routing is measured against. */
        FIXED,
        /** Providers ranked on live statistics, with a circuit breaker per provider. */
        ADAPTIVE
    }

    /** Per-provider circuit breaker settings (see ADR-0010). */
    public record Circuit(
            int windowSize, int minimumCalls, int failureRatePercent, Duration openDuration, int halfOpenCalls) {}
}