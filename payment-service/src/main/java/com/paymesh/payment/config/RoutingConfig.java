package com.paymesh.payment.config;

import com.paymesh.payment.application.routing.CooldownGate;
import com.paymesh.payment.domain.routing.ProviderScorer;
import com.paymesh.payment.domain.routing.ScoringPolicy;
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
}