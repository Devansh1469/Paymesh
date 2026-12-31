package com.paymesh.payment.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.webhooks")
public record WebhookProperties(
        boolean allowPrivateAddresses,
        boolean allowInsecureHttp,
        String secretEncryptionKey,
        Duration defaultSecretOverlap,
        int maxEndpointsPerMerchant) {}