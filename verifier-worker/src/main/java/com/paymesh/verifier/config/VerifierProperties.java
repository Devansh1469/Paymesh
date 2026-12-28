package com.paymesh.verifier.config;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "paymesh.verifier")
public record VerifierProperties(
        boolean enabled, long intervalMillis, Duration settleMargin, Path checkpointFile, int sampleSize) {}