package com.paymesh.payment.application;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderDirectory;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import com.paymesh.payment.domain.refund.ClaimedRefund;
import com.paymesh.payment.domain.refund.FeeShare;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundRepository;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Takes a pending refund to the provider and settles it. Used for the first
 * attempt, inline with
 * the request, and by the worker for every retry. The provider is called
 * outside any transaction.
 * A retry, a crash, or two processors racing can only repeat a call the
 * provider already treats as
 * idempotent (the refund id is its reference), and settling is a
 * compare-and-set on PENDING, so
 * a refund is settled, and its event queued, exactly once.
 */
@Component
public class RefundProcessor {

    private static final Logger log = LoggerFactory.getLogger(RefundProcessor.class);

    private final RefundRepository refunds;
    private final PaymentRepository payments;
    private final LedgerOutboxRepository outbox;
    private final ProviderDirectory providers;
    private final RefundSettings settings;
    private final RefundMetrics metrics;
    private final TransactionTemplate tx;
    private final Clock clock;

    private final MerchantNotifier notifier;

    public RefundProcessor(
            RefundRepository refunds,
            PaymentRepository payments,
            LedgerOutboxRepository outbox,
            ProviderDirectory providers,
            RefundSettings settings,
            RefundMetrics metrics,
            MerchantNotifier notifier,
            TransactionTemplate tx,
            Clock clock) {
        this.refunds = refunds;
        this.payments = payments;
        this.outbox = outbox;
        this.providers = providers;
        this.settings = settings;
        this.metrics = metrics;
        this.notifier = notifier;
        this.tx = tx;
        this.clock = clock;
    }

    public int runOnce() {
        return runOnce(clock.instant());
    }

    /** Time is a parameter so tests can move past a backoff without sleeping. */
    public int runOnce(Instant now) {
        List<ClaimedRefund> batch = refunds.claimDue(now, settings.lease(), settings.batchSize());
        // A provider that has just failed is not asked again within this batch: one
        // probe is enough to
        // know, and asking for every refund would only repeat the timeout. Other
        // providers carry on.
        Set<String> down = new HashSet<>();
        for (ClaimedRefund claimed : batch) {
            String provider = claimed.refund().provider();
            if (down.contains(provider)) {
                refunds.reschedule(claimed.refund().id(), now.plus(backoff(claimed.attempts())),
                        "skipped: provider unavailable");
                continue;
            }
            if (process(claimed, now).status() == RefundStatus.PENDING) {
                down.add(provider);
            }
        }
        return batch.size();
    }

    /**
     * @return the refund as it stands afterwards: settled, or still PENDING if the
     *         provider could not be reached
     */
    public Refund process(ClaimedRefund claimed, Instant now) {
        Refund refund = claimed.refund();
        return switch (ask(refund)) {
            case RefundOutcome.Refunded refunded -> succeed(refund, refunded.pspReference());
            case RefundOutcome.Rejected rejected ->
                fail(refund, "refused by %s: %s".formatted(refund.provider(), rejected.reason()));
            case RefundOutcome.Unavailable unavailable ->
                postpone(refund, claimed.attempts(), unavailable.reason(), now);
        };
    }

    private RefundOutcome ask(Refund refund) {
        Optional<PaymentProvider> provider = providers.find(refund.provider());
        if (provider.isEmpty()) {
            // A configuration problem, not a verdict on the refund: it keeps retrying,
            // loudly, until
            // the provider is configured again. Failing it would leave a customer
            // unrefunded.
            log.error("refund {} needs provider {}, which is not configured", refund.id(), refund.provider());
            return new RefundOutcome.Unavailable("provider " + refund.provider() + " is not configured");
        }
        try {
            // The refund id is the provider's reference for this refund, so repeating the
            // call is safe.
            return provider.get().refund(new RefundRequest(
                    refund.id().toString(), refund.paymentId(), refund.chargeReference(), refund.amount()));
        } catch (RuntimeException e) {
            log.error("provider {} threw instead of returning an outcome", refund.provider(), e);
            return new RefundOutcome.Unavailable("unexpected error: " + e.getClass().getSimpleName());
        }
    }

    /**
     * The status change, the fee share and the ledger event commit together. The
     * payment row is locked
     * so the share is worked out from exactly the refunds that have succeeded
     * before this one, which is
     * what makes the shares add up to the original fee (ADR-0018).
     */
    private Refund succeed(Refund refund, String pspReference) {
        Refund settled = tx.execute(status -> {
            Payment payment = payments.lockById(refund.paymentId())
                    .orElseThrow(() -> new IllegalStateException("refund " + refund.id() + " has no payment"));
            Money captureFee = outbox.captureFee(payment.id())
                    .orElseThrow(
                            () -> new IllegalStateException("no capture fee recorded for payment " + payment.id()));
            Money refundedBefore = Money.ofPaise(refunds.refundedFor(payment.id()));
            Money feeBack = FeeShare.of(payment.amount(), captureFee, refundedBefore, refund.amount());

            Refund next = refund.succeed(pspReference, feeBack, clock);
            if (!refunds.settle(refund, next)) {
                return null; // someone else settled it first (a lease expired while the provider was being
                             // called)
            }
            outbox.enqueueRefund(refund.id(), refund.paymentId(), clock.instant());
            notifier.refundCompleted(next);
            return next;
        });
        if (settled == null) {
            return current(refund);
        }
        metrics.completed(RefundStatus.SUCCEEDED);
        return settled;
    }

    private Refund fail(Refund refund, String reason) {
        Refund failed = refund.fail(reason, clock);
        Boolean settled = tx.execute(status -> {
            // Payment row first, then the refund row: the order every refund transaction
            // uses, so two paths
            // settling the same refund cannot wait on each other in a circle.
            payments.lockById(refund.paymentId())
                    .orElseThrow(() -> new IllegalStateException("refund " + refund.id() + " has no payment"));
            if (!refunds.settle(refund, failed)) {
                return false;
            }
            notifier.refundCompleted(failed);
            return true;
        });
        if (!Boolean.TRUE.equals(settled)) {
            return current(refund);
        }
        metrics.completed(RefundStatus.FAILED);
        log.warn("refund {} failed: {}", refund.id(), reason);
        return failed;
    }

    private Refund postpone(Refund refund, int attempts, String reason, Instant now) {
        refunds.reschedule(refund.id(), now.plus(backoff(attempts)), reason);
        log.warn("provider {} unavailable for refund {} (attempt {}): {}", refund.provider(), refund.id(), attempts,
                reason);
        return refund;
    }

    private Refund current(Refund refund) {
        return refunds.findById(refund.id())
                .orElseThrow(() -> new IllegalStateException("refund " + refund.id() + " vanished"));
    }

    private Duration backoff(int attempts) {
        // Doubles per attempt from the base, capped. The exponent is clamped so the
        // shift cannot overflow.
        long factor = 1L << Math.min(attempts - 1, 20);
        Duration delay = settings.baseBackoff().multipliedBy(factor);
        return delay.compareTo(settings.maxBackoff()) > 0 ? settings.maxBackoff() : delay;
    }
}