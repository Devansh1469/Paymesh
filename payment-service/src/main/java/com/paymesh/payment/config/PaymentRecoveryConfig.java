package com.paymesh.payment.config;

import com.paymesh.payment.application.RecoverySettings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(PaymentRecoveryProperties.class)
class PaymentRecoveryConfig {

    /** Keeps the application layer free of Spring configuration types. */
    @Bean
    RecoverySettings recoverySettings(PaymentRecoveryProperties props) {
        return new RecoverySettings(props.staleAfter(), props.batchSize());
    }
}