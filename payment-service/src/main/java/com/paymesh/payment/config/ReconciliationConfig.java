package com.paymesh.payment.config;

import com.paymesh.payment.adapter.out.psp.SimulatorSettlementSource;
import com.paymesh.payment.domain.reconciliation.SettlementSource;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ReconciliationConfig {

    /** A settlement file can be large, so this client waits much longer than the one used for charges. */
    @Bean
    SettlementSource settlementSource(PspProperties psp) {
        return new SimulatorSettlementSource(RestClients.create(psp.simulatorUrl(), psp.connectTimeout(), Duration.ofSeconds(30)));
    }
}