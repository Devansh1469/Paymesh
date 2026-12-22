package com.paymesh.payment.config;

import com.paymesh.payment.adapter.out.ledger.HttpLedgerGateway;
import com.paymesh.payment.application.RelaySettings;
import com.paymesh.payment.domain.FeePolicy;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@EnableConfigurationProperties({LedgerProperties.class, FeeProperties.class})
class LedgerConfig {

    @Bean
    FeePolicy feePolicy(FeeProperties props) {
        return new FeePolicy(props.basisPoints());
    }

    @Bean
    LedgerGateway ledgerGateway(LedgerProperties props) {
        return new HttpLedgerGateway(RestClients.create(props.url(), props.connectTimeout(), props.readTimeout()));
    }

    /** Keeps the application layer free of Spring configuration types. */
    @Bean
    RelaySettings relaySettings(LedgerProperties props) {
        LedgerProperties.Relay relay = props.relay();
        return new RelaySettings(relay.lease(), relay.batchSize(), relay.baseBackoff(), relay.maxBackoff());
    }
}