package com.paymesh.payment.config;

import com.paymesh.payment.application.routing.CooldownGate;
import com.paymesh.payment.domain.routing.ProviderScorer;
import com.paymesh.payment.domain.routing.ScoringPolicy;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.util.Random;
import java.util.random.RandomGenerator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(RoutingProperties.class)
class RoutingConfig {

    @Bean
    ScoringPolicy scoringPolicy(RoutingProperties props) {
        return new ScoringPolicy(
                props.minSamples(), props.availabilityExponent(), props.latencyReferenceMillis(), props.minScore());
    }

    @Bean
    ProviderScorer providerScorer(ScoringPolicy policy) {
        return new ProviderScorer(policy);
    }

    /** One gate for all Redis use in routing, so a single failure quiets both reads and writes. */
    @Bean
    CooldownGate redisCooldownGate(RoutingProperties props, Clock clock) {
        return new CooldownGate(clock, props.redisCooldown());
    }

    // java.util.Random is thread-safe, which matters under concurrent payments; newer generators are not.
    @Bean
    RandomGenerator routingRandom() {
        return new Random();
    }

    @Bean
    CircuitBreakerRegistry circuitBreakerRegistry(RoutingProperties props) {
        RoutingProperties.Circuit circuit = props.circuit();
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(circuit.windowSize())
                .minimumNumberOfCalls(circuit.minimumCalls())
                .failureRateThreshold(circuit.failureRatePercent())
                .waitDurationInOpenState(circuit.openDuration())
                .permittedNumberOfCallsInHalfOpenState(circuit.halfOpenCalls())
                // Routing stops calling an open provider, so nothing would ever trigger the move to
                // half-open on its own. The timer-driven transition is what lets a provider recover.
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build();
        return CircuitBreakerRegistry.of(config);
    }

    /** Shows when routing has quietly fallen back to the configured order because Redis is unreachable. */
    @Bean
    MeterBinder routingStatsMetrics(CooldownGate gate) {
        return registry -> Gauge.builder("paymesh.routing.stats.degraded", gate, g -> g.isCoolingDown() ? 1 : 0)
                .description("1 while routing statistics (Redis) are being skipped and the configured order is used")
                .register(registry);
    }
}