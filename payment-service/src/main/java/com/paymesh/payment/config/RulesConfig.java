package com.paymesh.payment.config;

import com.paymesh.payment.application.rules.CachedRuleSource;
import com.paymesh.payment.application.rules.KnownProviders;
import com.paymesh.payment.domain.rules.RoutingRuleRepository;
import java.time.Clock;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RulesConfig {

    @Bean
    CachedRuleSource ruleSource(RoutingRuleRepository repository, Clock clock, RoutingProperties routing) {
        return new CachedRuleSource(repository, clock, routing.rulesRefresh());
    }

    @Bean
    KnownProviders knownProviders(PspProperties psp) {
        return new KnownProviders(Set.copyOf(psp.providers()));
    }
}