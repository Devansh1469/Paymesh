package com.paymesh.verifier.config;

import com.paymesh.verifier.application.VerificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The only place that knows verification runs on a timer. Tests switch it off and run it by hand. */
@Component
@ConditionalOnProperty(prefix = "paymesh.verifier", name = "enabled", havingValue = "true", matchIfMissing = true)
class VerifierScheduler {

    private static final Logger log = LoggerFactory.getLogger(VerifierScheduler.class);

    private final VerificationService verification;

    VerifierScheduler(VerificationService verification) {
        this.verification = verification;
    }

    // fixedDelay, not fixedRate: a slow run never overlaps itself.
    @Scheduled(fixedDelayString = "${paymesh.verifier.interval-millis}")
    void run() {
        try {
            verification.runNow();
        } catch (RuntimeException e) {
            log.error("verification run failed unexpectedly", e);
        }
    }
}