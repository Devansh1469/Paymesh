package com.paymesh.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.refunds")
public record RefundProperties(Worker worker) {

    public record Worker(
            boolean enabled,
            long pollIntervalMillis,
            Duration lease,
            int batchSize,
            Duration baseBackoff,
            Duration maxBackoff) {}
}