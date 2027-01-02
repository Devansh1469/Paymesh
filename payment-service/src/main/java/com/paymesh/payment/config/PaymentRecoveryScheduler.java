package com.paymesh.payment.config;

import com.paymesh.payment.application.StuckPaymentRecovery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The only place that knows recovery runs on a timer; the sweeper itself is plain logic. */
@Component
class PaymentRecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(PaymentRecoveryScheduler.class);

    private final StuckPaymentRecovery recovery;
    private final boolean enabled;

    PaymentRecoveryScheduler(StuckPaymentRecovery recovery, PaymentRecoveryProperties properties) {
        this.recovery = recovery;
        this.enabled = properties.enabled();
    }

    // fixedDelay, not fixedRate: a slow batch never overlaps itself.
    @Scheduled(fixedDelayString = "${paymesh.payments.recovery.poll-interval-millis}")
    void poll() {
        if (!enabled) {
            return;
        }
        try {
            recovery.runOnce();
        } catch (RuntimeException e) {
            log.error("stuck payment recovery poll failed", e);
        }
    }
}