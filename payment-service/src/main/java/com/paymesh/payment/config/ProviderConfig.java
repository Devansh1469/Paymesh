package com.paymesh.payment.config;

import com.paymesh.payment.adapter.out.psp.SimulatorPaymentProvider;
import com.paymesh.payment.application.FixedOrderProviderSelector;
import com.paymesh.payment.application.routing.AdaptiveProviderSelector;
import com.paymesh.payment.application.routing.CooldownGate;
import com.paymesh.payment.application.routing.StatsRecordingProvider;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import com.paymesh.payment.domain.routing.ProviderScorer;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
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

    @Bean
    ProviderSelector providerSelector(
            PspProperties psp,
            RoutingProperties routing,
            ProviderStatsStore stats,
            ProviderScorer scorer,
            CooldownGate gate,
            RandomGenerator random) {
        RestClient client = RestClients.create(psp.simulatorUrl(), psp.connectTimeout(), psp.readTimeout());
        List<PaymentProvider> providers = psp.providers().stream()
                .<PaymentProvider>map(name -> new SimulatorPaymentProvider(name, client))
                .toList();

        log.info("provider routing strategy: {}", routing.strategy());
        return switch (routing.strategy()) {
            case FIXED -> new FixedOrderProviderSelector(providers);
            case ADAPTIVE -> {
                // The recorder wraps the real adapter directly; see StatsRecordingProvider.
                List<PaymentProvider> measured = providers.stream()
                        .<PaymentProvider>map(provider -> new StatsRecordingProvider(provider, stats, gate))
                        .toList();
                yield new AdaptiveProviderSelector(measured, stats, scorer, random, gate);
            }
        };
    }
}