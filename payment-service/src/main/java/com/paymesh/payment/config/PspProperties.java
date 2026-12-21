package com.paymesh.payment.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.psp")
public record PspProperties(
        String simulatorUrl, Duration connectTimeout, Duration readTimeout, List<String> providers) {}