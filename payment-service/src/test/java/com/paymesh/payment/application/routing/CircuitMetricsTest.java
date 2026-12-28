package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CircuitMetricsTest {

    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final CircuitBreaker breaker = CircuitBreaker.of(
            "metrics-" + UUID.randomUUID(),
            CircuitBreakerConfig.custom()
                    .slidingWindowSize(4)
                    .minimumNumberOfCalls(4)
                    .failureRateThreshold(50)
                    .waitDurationInOpenState(Duration.ofMinutes(10))
                    .permittedNumberOfCallsInHalfOpenState(2)
                    .build());

    @org.junit.jupiter.api.BeforeEach
    void bind() {
        CircuitMetrics.bind(breaker, "alpha", registry);
    }

    private double state() {
        return registry.get("paymesh.circuit.state").tag("provider", "alpha").gauge().value();
    }

    private double rejected() {
        return registry.get("paymesh.circuit.rejected").tag("provider", "alpha").functionCounter().count();
    }

    @Test
    void reportsClosedAsZero() {
        assertThat(state()).isZero();
    }

    @Test
    void reportsHalfOpenAsOneAndOpenAsTwo() {
        breaker.transitionToOpenState();
        assertThat(state()).isEqualTo(2);

        breaker.transitionToHalfOpenState();
        assertThat(state()).isEqualTo(1);

        breaker.transitionToClosedState();
        assertThat(state()).isZero();
    }

    @Test
    void aForcedOpenCircuitCountsAsOpen() {
        breaker.transitionToForcedOpenState();

        assertThat(state()).isEqualTo(2);
    }

    @Test
    void countsCallsTheOpenCircuitRefused() {
        breaker.transitionToOpenState();

        breaker.tryAcquirePermission();
        breaker.tryAcquirePermission();

        assertThat(rejected()).isEqualTo(2);
    }
}