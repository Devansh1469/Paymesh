package com.paymesh.payment.application.routing;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/** Publishes a circuit breaker's state and refusals. */
public final class CircuitMetrics {

    private CircuitMetrics() {}

    public static void bind(CircuitBreaker breaker, String provider, MeterRegistry registry) {
        Gauge.builder("paymesh.circuit.state", breaker, b -> stateCode(b.getState()))
                .description("Circuit breaker state per provider: 0 closed, 1 half-open (probing), 2 open")
                .tag("provider", provider)
                .register(registry);
        FunctionCounter.builder("paymesh.circuit.rejected", breaker, b -> b.getMetrics().getNumberOfNotPermittedCalls())
                .description("Calls refused because the circuit was open")
                .tag("provider", provider)
                .register(registry);
    }

    /** Ordered by severity, so a graph of the state reads as "higher is worse". */
    static double stateCode(CircuitBreaker.State state) {
        return switch (state) {
            case HALF_OPEN -> 1;
            case OPEN, FORCED_OPEN -> 2;
            default -> 0;
        };
    }
}