package com.paymesh.payment;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the HTTP settlement source so tests never call a provider. Import it on a test class. */
@TestConfiguration
public class StubSettlementSource {

    @Bean
    @Primary
    ScriptedSettlementSource scriptedSettlementSource() {
        return new ScriptedSettlementSource();
    }
}