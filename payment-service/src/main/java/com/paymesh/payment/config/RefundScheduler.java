package com.paymesh.payment.config;

import com.paymesh.payment.application.RefundProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The only place that knows the refund worker runs on a timer; the processor itself is plain logic. */
@Component
class RefundScheduler {

    private static final Logger log = LoggerFactory.getLogger(RefundScheduler.class);

    private final RefundProcessor processor;
    private final boolean enabled;

    RefundScheduler(RefundProcessor processor, RefundProperties properties) {
        this.processor = processor;
        this.enabled = properties.worker().enabled();
    }

    // fixedDelay, not fixedRate: a slow batch never overlaps itself.
    @Scheduled(fixedDelayString = "${paymesh.refunds.worker.poll-interval-millis}")
    void poll() {
        if (!enabled) {
            return;
        }
        try {
            processor.runOnce();
        } catch (RuntimeException e) {
            // A failed poll (e.g. database down) must not kill the schedule.
            log.error("refund worker poll failed", e);
        }
    }
}