package com.paymesh.payment.config;

import com.paymesh.payment.application.RefundSettings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(RefundProperties.class)
class RefundConfig {

    /** Keeps the application layer free of Spring configuration types. */
    @Bean
    RefundSettings refundSettings(RefundProperties props) {
        RefundProperties.Worker worker = props.worker();
        return new RefundSettings(worker.lease(), worker.batchSize(), worker.baseBackoff(), worker.maxBackoff());
    }
}