package com.paymesh.payment;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the HTTP ledger gateway so tests never call a real ledger. Import it on a test class. */
@TestConfiguration
public class StubLedger {

    @Bean
    @Primary
    ScriptedLedgerGateway scriptedLedgerGateway() {
        return new ScriptedLedgerGateway();
    }
}