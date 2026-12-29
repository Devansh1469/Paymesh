package com.paymesh.payment.config;

import com.paymesh.payment.adapter.out.psp.SimulatorPaymentProvider;
import com.paymesh.payment.application.ConfiguredProviderDirectory;
import com.paymesh.payment.application.FixedOrderProviderSelector;
import com.paymesh.payment.application.routing.AdaptiveProviderSelector;
import com.paymesh.payment.application.routing.CircuitBreakingProvider;
import com.paymesh.payment.application.routing.CircuitMetrics;
import com.paymesh.payment.application.routing.CooldownGate;
import com.paymesh.payment.application.routing.HealthFilteringSelector;
import com.paymesh.payment.application.routing.MeteredProvider;
import com.paymesh.payment.application.routing.StatsRecordingProvider;
import com.paymesh.payment.application.rules.RuleApplyingSelector;
import com.paymesh.payment.application.rules.RuleSource;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import com.paymesh.payment.domain.routing.ProviderScorer;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(PspProperties.class)
class ProviderConfig {

    private static final Logger log = LoggerFactory.getLogger(ProviderConfig.class);

    /**
     * Every configured provider, decorated for the active strategy, in configured order. Charges are routed
     * by the selector below; a refund looks its provider up here by name, because it must go to the provider
     * that captured the payment.
     */
    @Bean
    ConfiguredProviderDirectory providerDirectory(
            PspProperties psp,
            RoutingProperties routing,
            ProviderStatsStore stats,
            CooldownGate gate,
            CircuitBreakerRegistry breakers,
            MeterRegistry meters) {
        RestClient client = RestClients.create(psp.simulatorUrl(), psp.connectTimeout(), psp.readTimeout());
        // Every provider is measured, under either strategy, so the two can be compared on one dashboard.
        List<PaymentProvider> providers = psp.providers().stream()
                .<PaymentProvider>map(name -> new MeteredProvider(new SimulatorPaymentProvider(name, client), meters))
                .toList();

        log.info("provider routing strategy: {}", routing.strategy());
        List<PaymentProvider> decorated = switch (routing.strategy()) {
            case FIXED -> providers;
            case ADAPTIVE -> providers.stream()
                    .<PaymentProvider>map(provider -> {
                        // From the outside in: breaker, then recorder, then the meter, then the real adapter.
                        // The recorder and the meter sit inside the breaker, so calls the breaker refuses never
                        // reach either and are never mistaken for provider failures.
                        CircuitBreaker breaker = breakers.circuitBreaker(provider.name());
                        CircuitMetrics.bind(breaker, provider.name(), meters);
                        return new CircuitBreakingProvider(new StatsRecordingProvider(provider, stats, gate), breaker);
                    })
                    .toList();
        };
        return new ConfiguredProviderDirectory(decorated);
    }

    @Bean
    ProviderSelector providerSelector(
            ConfiguredProviderDirectory directory,
            RoutingProperties routing,
            ProviderStatsStore stats,
            ProviderScorer scorer,
            CooldownGate gate,
            RandomGenerator random,
            RuleSource rules) {
        ProviderSelector base = switch (routing.strategy()) {
            case FIXED -> new FixedOrderProviderSelector(directory.all());
            case ADAPTIVE -> new AdaptiveProviderSelector(directory.all(), stats, scorer, random, gate);
        };
        // Rules adjust the order the strategy chose. Health filtering runs last, so a preferred
        // provider whose circuit is open is still skipped. (Without breakers it is a no-op.)
        return new HealthFilteringSelector(new RuleApplyingSelector(base, rules));
    }
}