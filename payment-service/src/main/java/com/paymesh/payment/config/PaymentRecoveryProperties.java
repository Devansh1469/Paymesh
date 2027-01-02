package com.paymesh.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.payments.recovery")
public record PaymentRecoveryProperties(boolean enabled, long pollIntervalMillis, Duration staleAfter, int batchSize) {}