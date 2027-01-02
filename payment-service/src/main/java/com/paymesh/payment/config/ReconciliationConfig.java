package com.paymesh.payment.config;

import com.paymesh.payment.adapter.out.ledger.HttpLedgerReader;
import com.paymesh.payment.adapter.out.psp.SimulatorSettlementSource;
import com.paymesh.payment.application.reconciliation.ReconciliationSettings;
import com.paymesh.payment.domain.reconciliation.LedgerReader;
import com.paymesh.payment.domain.reconciliation.SettlementSource;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ReconciliationProperties.class)
class ReconciliationConfig {

    /** A settlement file can be large, so this client waits much longer than the one used for charges. */
    @Bean
    SettlementSource settlementSource(PspProperties psp) {
        return new SimulatorSettlementSource(RestClients.create(psp.simulatorUrl(), psp.connectTimeout(), Duration.ofSeconds(30)));
    }

    @Bean
    LedgerReader ledgerReader(ReconciliationProperties props) {
        return new HttpLedgerReader(RestClients.create(props.ledgerUrl(), Duration.ofSeconds(3), Duration.ofSeconds(15)));
    }

    @Bean
    ReconciliationSettings reconciliationSettings(ReconciliationProperties props) {
        return new ReconciliationSettings(props.windowMargin(), props.ledgerSettleMargin());
    }
}