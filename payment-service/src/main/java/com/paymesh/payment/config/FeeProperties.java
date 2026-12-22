package com.paymesh.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.fee")
public record FeeProperties(int basisPoints) {}