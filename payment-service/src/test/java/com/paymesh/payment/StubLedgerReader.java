package com.paymesh.payment;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the HTTP ledger reader so tests never call a ledger. Import it on a test class. */
@TestConfiguration
public class StubLedgerReader {

    @Bean
    @Primary
    ScriptedLedgerReader scriptedLedgerReader() {
        return new ScriptedLedgerReader();
    }
}