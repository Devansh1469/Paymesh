package com.paymesh.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.ledger")
public record LedgerProperties(String url, Duration connectTimeout, Duration readTimeout, Relay relay) {

    public record Relay(
            boolean enabled,
            long pollIntervalMillis,
            Duration lease,
            int batchSize,
            Duration baseBackoff,
            Duration maxBackoff) {}
}