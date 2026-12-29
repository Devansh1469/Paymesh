package com.paymesh.payment.application;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import com.paymesh.payment.domain.ledger.OutboxItem;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundRepository;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Delivers queued captures and refunds to the ledger. At-least-once: a crash after the transport
 * accepted an event but before the row was marked done just means a redelivery, which the ledger
 * absorbs through the entry's reference. No database transaction is held during delivery.
 */
@Component
public class LedgerRelay {

    private static final Logger log = LoggerFactory.getLogger(LedgerRelay.class);

    private final LedgerOutboxRepository outbox;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final LedgerGateway ledger;
    private final RelaySettings settings;
    private final Clock clock;

    public LedgerRelay(
            LedgerOutboxRepository outbox,
            PaymentRepository payments,
            RefundRepository refunds,
            LedgerGateway ledger,
            RelaySettings settings,
            Clock clock) {
        this.outbox = outbox;
        this.payments = payments;
        this.refunds = refunds;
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
        boolean transportDown = false;
        for (OutboxItem item : batch) {
            if (transportDown) {
                // Once the transport has failed, trying every remaining row would only repeat the
                // timeout fifty times, and outlast the lease the batch was claimed under. One probe
                // is enough to know; the rest simply wait their turn again.
                outbox.reschedule(item.id(), now.plus(backoff(item.attempts())), "skipped: ledger transport unavailable");
                continue;
            }
            transportDown = deliver(item, now) instanceof LedgerOutcome.Unavailable;
        }
        return batch.size();
    }

    private LedgerOutcome deliver(OutboxItem item, Instant now) {
        LedgerOutcome outcome = attempt(item);

        switch (outcome) {
            case LedgerOutcome.Delivered delivered -> outbox.markDone(item.id(), now);
            case LedgerOutcome.Rejected rejected -> {
                log.error("{} for payment {} can never be delivered: {}", describe(item), item.paymentId(), rejected.reason());
                outbox.markDead(item.id(), rejected.reason());
            }
            case LedgerOutcome.Unavailable unavailable -> {
                log.warn("ledger transport unavailable for {} of payment {} (attempt {}): {}",
                        describe(item), item.paymentId(), item.attempts(), unavailable.reason());
                outbox.reschedule(item.id(), now.plus(backoff(item.attempts())), unavailable.reason());
            }
        }
        return outcome;
    }

    private LedgerOutcome attempt(OutboxItem item) {
        Supplier<LedgerOutcome> delivery;
        try {
            delivery = switch (item) {
                case OutboxItem.CaptureDelivery capture -> {
                    PaymentCaptured event = captureEvent(capture);
                    yield () -> ledger.recordCapture(event);
                }
                case OutboxItem.RefundDelivery refund -> {
                    PaymentRefunded event = refundEvent(refund);
                    yield () -> ledger.recordRefund(event);
                }
            };
        } catch (IllegalArgumentException e) {
            // The stored amounts do not make a valid event, and no retry can change that.
            return new LedgerOutcome.Rejected("invalid " + describe(item) + ": " + e.getMessage());
        } catch (RuntimeException e) {
            return unexpected(item, e);
        }
        try {
            return delivery.get();
        } catch (RuntimeException e) {
            // One bad item must not strand the rest of the batch; it is retried like an outage.
            return unexpected(item, e);
        }
    }

    private LedgerOutcome unexpected(OutboxItem item, RuntimeException e) {
        log.error("unexpected failure delivering {} for payment {}", describe(item), item.paymentId(), e);
        return new LedgerOutcome.Unavailable("unexpected error: " + e.getClass().getSimpleName());
    }

    /** The same payment always yields the same event, so every retry sends identical bytes. */
    private PaymentCaptured captureEvent(OutboxItem.CaptureDelivery item) {
        Payment payment = payments.findById(item.paymentId())
                .orElseThrow(() -> new IllegalStateException("outbox row without a payment: " + item.paymentId()));
        return PaymentCaptured.of(
                payment.id(),
                payment.merchantId(),
                payment.provider(),
                payment.amount().paise(),
                item.fee().paise(),
                payment.updatedAt());
    }

    /** The same refund always yields the same event: its fields are fixed when it succeeds and never change. */
    private PaymentRefunded refundEvent(OutboxItem.RefundDelivery item) {
        Refund refund = refunds.findById(item.refundId())
                .orElseThrow(() -> new IllegalStateException("outbox row without a refund: " + item.refundId()));
        if (refund.status() != RefundStatus.SUCCEEDED) {
            throw new IllegalStateException("outbox row for refund " + refund.id() + ", which is " + refund.status());
        }
        return PaymentRefunded.of(
                refund.id(),
                refund.paymentId(),
                refund.merchantId(),
                refund.provider(),
                refund.amount().paise(),
                refund.feeRefund().paise(),
                refund.updatedAt());
    }

    private static String describe(OutboxItem item) {
        return item instanceof OutboxItem.CaptureDelivery ? "capture" : "refund";
    }

    private Duration backoff(int attempts) {
        // Doubles per attempt from the base, capped. The exponent is clamped so the shift cannot overflow.
        long factor = 1L << Math.min(attempts - 1, 20);
        Duration delay = settings.baseBackoff().multipliedBy(factor);
        return delay.compareTo(settings.maxBackoff()) > 0 ? settings.maxBackoff() : delay;
    }
}