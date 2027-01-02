package com.paymesh.payment.application;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.FeePolicy;
import com.paymesh.payment.domain.IdempotencyRecord;
import com.paymesh.payment.domain.IdempotencyRepository;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentAttempt;
import com.paymesh.payment.domain.PaymentAttemptRepository;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final IdempotencyRepository keys;
    private final LedgerOutboxRepository outbox;
    private final ProviderSelector selector;
    private final FeePolicy fees;
    private final TransactionTemplate tx;
    private final Clock clock;

    private final PaymentMetrics metrics;

    private final MerchantNotifier notifier;

    public PaymentService(
            PaymentRepository payments,
            PaymentAttemptRepository attempts,
            IdempotencyRepository keys,
            LedgerOutboxRepository outbox,
            ProviderSelector selector,
            FeePolicy fees,
            PaymentMetrics metrics,
            MerchantNotifier notifier,
            TransactionTemplate tx,
            Clock clock) {
        this.payments = payments;
        this.attempts = attempts;
        this.keys = keys;
        this.outbox = outbox;
        this.selector = selector;
        this.fees = fees;
        this.metrics = metrics;
        this.notifier = notifier;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * Deliberately not @Transactional. The idempotency claim and each state change
     * are short
     * transactions of their own, because a transaction spanning the PSP call would
     * hold a
     * database connection for as long as the slowest provider takes to answer.
     */
    public PaymentResult create(CreatePaymentCommand command) {
        // CREATED is never observable, so the payment is stored already PROCESSING.
        Payment payment = Payment.create(command.merchantId(), command.amount(), command.method(), clock)
                .startProcessing(clock);
        IdempotencyRecord claim = new IdempotencyRecord(
                command.merchantId(), command.idempotencyKey(), command.fingerprint(), payment.id(),
                payment.createdAt());

        // Key and payment commit together, so a visible key always has its payment.
        // Concurrent
        // requests with the same key block on the unique index, then see the winner's
        // row.
        boolean claimed = Boolean.TRUE.equals(tx.execute(status -> {
            if (!keys.claim(claim)) {
                return false;
            }
            payments.insert(payment);
            return true;
        }));

        if (!claimed) {
            return replay(command);
        }
        Payment settled = process(payment);
        PaymentView view = view(settled);
        metrics.completed(settled.status(), view.attempts().size());
        return new PaymentResult(view, true);
    }

    public PaymentView get(UUID id) {
        return view(payments.findById(id).orElseThrow(() -> new PaymentNotFoundException(id)));
    }

    /**
     * Settles a payment that a crash left PROCESSING. If a provider had already approved it, it succeeded. Otherwise it
     * is failed, and not charged again: a second charge attempt could double-charge, and a charge that did happen
     * without being recorded is exactly what reconciliation reports for an operator to reverse.
     *
     * @throws IllegalStateException if the payment was settled by someone else in the meantime (compare-and-set)
     */
    public Payment recoverStuck(Payment stuck) {
        return attempts.findApproval(stuck.id())
                .map(approval -> settleSucceeded(stuck, approval.provider()))
                .orElseGet(() -> settleFailed(stuck, stuck.fail(
                        "interrupted before an outcome was recorded; a charge that did happen is found by reconciliation", clock)));
    }

    private PaymentResult replay(CreatePaymentCommand command) {
        IdempotencyRecord existing = keys.find(command.merchantId(), command.idempotencyKey())
                .orElseThrow(() -> new IllegalStateException("idempotency key reported as used but not found"));
        if (!existing.requestHash().equals(command.fingerprint())) {
            throw new IdempotencyKeyMismatchException();
        }
        Payment payment = payments.findById(existing.paymentId())
                .orElseThrow(() -> new IllegalStateException("idempotency key points at a missing payment"));
        // Not terminal means the first request is still running (or crashed; stale
        // payments are
        // recovered by a sweeper added later). Answering with the half-done state would
        // mislead.
        if (!payment.status().isTerminal()) {
            throw new RequestInProgressException();
        }
        return new PaymentResult(view(payment), false);
    }

    private Payment process(Payment payment) {
        int attemptNumber = 0;
        for (PaymentProvider provider : selector.candidates(payment)) {
            attemptNumber++;
            long startedAt = System.nanoTime();
            ChargeOutcome outcome = chargeSafely(provider, ChargeRequest.forAttempt(payment, attemptNumber));
            long latencyMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

            // Written as it happens, so the trail survives a crash mid-payment.
            attempts.insert(PaymentAttempt.of(
                    payment.id(), attemptNumber, provider.name(), outcome, latencyMillis, clock.instant()));

            // Only Unavailable falls through to the next provider; see ChargeOutcome.
            switch (outcome) {
                case ChargeOutcome.Approved approved -> {
                    return settleSucceeded(payment, provider.name());
                }
                case ChargeOutcome.Declined declined -> {
                    return settleFailed(payment, payment.fail("declined: " + declined.reason(), clock));
                }
                case ChargeOutcome.Unavailable unavailable ->
                    log.warn("provider {} unavailable for payment {}: {}",
                            provider.name(), payment.id(), unavailable.reason());
            }
        }
        return settleFailed(payment, payment.fail("no provider available", clock));
    }

    /**
     * The status change and the ledger task commit together (transactional outbox).
     * A payment
     * can therefore never be SUCCEEDED without its ledger posting queued, and a
     * ledger outage
     * cannot undo a charge that already happened.
     */
    private Payment settleSucceeded(Payment previous, String provider) {
        Payment next = previous.succeed(provider, clock);
        Money fee = fees.feeFor(next.amount());
        tx.executeWithoutResult(status -> {
            payments.update(previous, next);
            outbox.enqueue(next.id(), fee, clock.instant());
            notifier.paymentCompleted(next);
        });
        return next;
    }

    /**
     * The contract says providers must not throw. If one does anyway, fail over
     * instead of stranding the payment.
     */
    private ChargeOutcome chargeSafely(PaymentProvider provider, ChargeRequest request) {
        try {
            return provider.charge(request);
        } catch (RuntimeException e) {
            log.error("provider {} threw instead of returning an outcome", provider.name(), e);
            return new ChargeOutcome.Unavailable("unexpected error: " + e.getClass().getSimpleName());
        }
    }

    /**
     * The status change and the merchant notification commit together, like a
     * success does.
     */
    private Payment settleFailed(Payment previous, Payment next) {
        tx.executeWithoutResult(status -> {
            payments.update(previous, next);
            notifier.paymentCompleted(next);
        });
        return next;
    }

    private PaymentView view(Payment payment) {
        return new PaymentView(payment, attempts.findByPaymentId(payment.id()));
    }

}