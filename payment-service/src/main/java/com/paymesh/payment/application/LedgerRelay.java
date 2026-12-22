package com.paymesh.payment.application;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.ledger.CaptureEntry;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import com.paymesh.payment.domain.ledger.OutboxItem;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Delivers queued captures to the ledger. At-least-once: a crash after the ledger accepted an
 * entry but before the row was marked done just means a redelivery, which the ledger absorbs
 * through the entry's reference. No database transaction is held while the ledger is called.
 */
@Component
public class LedgerRelay {

    private static final Logger log = LoggerFactory.getLogger(LedgerRelay.class);

    private final LedgerOutboxRepository outbox;
    private final PaymentRepository payments;
    private final LedgerGateway ledger;
    private final RelaySettings settings;
    private final Clock clock;

    public LedgerRelay(
            LedgerOutboxRepository outbox,
            PaymentRepository payments,
            LedgerGateway ledger,
            RelaySettings settings,
            Clock clock) {
        this.outbox = outbox;
        this.payments = payments;
        this.ledger = ledger;
        this.settings = settings;
        this.clock = clock;
    }

    public int runOnce() {
        return runOnce(clock.instant());
    }

    /** Time is a parameter so tests can move past a backoff without sleeping. */
    public int runOnce(Instant now) {
        List<OutboxItem> batch = outbox.claimDue(now, settings.lease(), settings.batchSize());
        for (OutboxItem item : batch) {
            deliver(item, now);
        }
        return batch.size();
    }

    private void deliver(OutboxItem item, Instant now) {
        LedgerOutcome outcome;
        try {
            outcome = ledger.recordCapture(entryFor(item));
        } catch (RuntimeException e) {
            // One bad item must not strand the rest of the batch; it is retried like an outage.
            log.error("unexpected failure delivering ledger entry for payment {}", item.paymentId(), e);
            outcome = new LedgerOutcome.Unavailable("unexpected error: " + e.getClass().getSimpleName());
        }

        switch (outcome) {
            case LedgerOutcome.Recorded recorded -> outbox.markDone(item.id(), now);
            case LedgerOutcome.Rejected rejected -> {
                log.error("ledger rejected the entry for payment {}: {}", item.paymentId(), rejected.reason());
                outbox.markDead(item.id(), rejected.reason());
            }
            case LedgerOutcome.Unavailable unavailable -> {
                log.warn("ledger unavailable for payment {} (attempt {}): {}",
                        item.paymentId(), item.attempts(), unavailable.reason());
                outbox.reschedule(item.id(), now.plus(backoff(item.attempts())), unavailable.reason());
            }
        }
    }

    private CaptureEntry entryFor(OutboxItem item) {
        Payment payment = payments.findById(item.paymentId())
                .orElseThrow(() -> new IllegalStateException("outbox row without a payment: " + item.paymentId()));
        return new CaptureEntry(
                payment.id(), payment.provider(), payment.merchantId(), payment.amount(), item.fee());
    }

    private Duration backoff(int attempts) {
        // Doubles per attempt from the base, capped. The exponent is clamped so the shift cannot overflow.
        long factor = 1L << Math.min(attempts - 1, 20);
        Duration delay = settings.baseBackoff().multipliedBy(factor);
        return delay.compareTo(settings.maxBackoff()) > 0 ? settings.maxBackoff() : delay;
    }
}