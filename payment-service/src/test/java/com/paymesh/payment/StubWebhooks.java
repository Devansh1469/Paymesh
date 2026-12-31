package com.paymesh.payment;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the HTTP webhook sender so tests never call a merchant. Import it on a test class. */
@TestConfiguration
public class StubWebhooks {

    @Bean
    @Primary
    ScriptedWebhookSender scriptedWebhookSender() {
        return new ScriptedWebhookSender();
    }
}