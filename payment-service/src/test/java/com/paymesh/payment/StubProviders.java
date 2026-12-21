package com.paymesh.payment;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the HTTP-backed selector so tests never call a PSP. Import it on a test class. */
@TestConfiguration
public class StubProviders {

    @Bean
    @Primary
    SwitchableProviderSelector switchableProviderSelector() {
        return new SwitchableProviderSelector();
    }
}