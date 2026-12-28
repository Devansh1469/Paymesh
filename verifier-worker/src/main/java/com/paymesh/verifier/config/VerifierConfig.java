package com.paymesh.verifier.config;

import com.paymesh.verifier.adapter.out.file.FileCheckpointStore;
import com.paymesh.verifier.adapter.out.metrics.VerifierMetrics;
import com.paymesh.verifier.application.InvariantVerifier;
import com.paymesh.verifier.domain.CheckpointStore;
import com.paymesh.verifier.domain.LedgerAuditor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(VerifierProperties.class)
class VerifierConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    CheckpointStore checkpointStore(VerifierProperties props) {
        return new FileCheckpointStore(props.checkpointFile());
    }

    @Bean
    InvariantVerifier invariantVerifier(
            LedgerAuditor auditor, CheckpointStore checkpoints, Clock clock, VerifierProperties props) {
        return new InvariantVerifier(auditor, checkpoints, clock, props.settleMargin(), props.sampleSize());
    }

    @Bean
    VerifierMetrics verifierMetrics(MeterRegistry registry) {
        return new VerifierMetrics(registry);
    }
}