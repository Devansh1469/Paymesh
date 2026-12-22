package com.paymesh.payment.config;

import com.paymesh.payment.application.LedgerRelay;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The only place that knows the relay runs on a timer; the relay itself is plain logic. */
@Component
class LedgerRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(LedgerRelayScheduler.class);

    private final LedgerRelay relay;
    private final boolean enabled;

    LedgerRelayScheduler(LedgerRelay relay, LedgerProperties properties) {
        this.relay = relay;
        this.enabled = properties.relay().enabled();
    }

    // fixedDelay, not fixedRate: a slow batch never overlaps itself.
    @Scheduled(fixedDelayString = "${paymesh.ledger.relay.poll-interval-millis}")
    void poll() {
        if (!enabled) {
            return;
        }
        try {
            relay.runOnce();
        } catch (RuntimeException e) {
            // A failed poll (e.g. database down) must not kill the schedule.
            log.error("ledger relay poll failed", e);
        }
    }
}