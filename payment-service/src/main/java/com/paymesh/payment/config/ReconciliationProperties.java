package com.paymesh.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.reconciliation")
public record ReconciliationProperties(String ledgerUrl, Duration windowMargin, Duration ledgerSettleMargin) {}