package com.paymesh.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.ledger")
public record LedgerProperties(
        Transport transport,
        String url,
        Duration connectTimeout,
        Duration readTimeout,
        Duration kafkaSendTimeout,
        Relay relay) {

    public enum Transport {
        /** Capture events are published to Kafka and booked by the ledger's consumer. */
        KAFKA,
        /** Capture events are posted to the ledger's /captures endpoint. */
        HTTP
    }

    public record Relay(
            boolean enabled,
            long pollIntervalMillis,
            Duration lease,
            int batchSize,
            Duration baseBackoff,
            Duration maxBackoff) {}
}