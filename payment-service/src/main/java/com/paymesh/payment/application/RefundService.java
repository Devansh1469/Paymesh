package com.paymesh.payment.application;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentAttempt;
import com.paymesh.payment.domain.PaymentAttemptRepository;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.PaymentStatus;
import com.paymesh.payment.domain.refund.ClaimedRefund;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundIdempotencyRecord;
import com.paymesh.payment.domain.refund.RefundIdempotencyRepository;
import com.paymesh.payment.domain.refund.RefundNotAllowedException;
import com.paymesh.payment.domain.refund.RefundRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RefundService {

    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final RefundRepository refunds;
    private final RefundIdempotencyRepository keys;
    private final RefundProcessor processor;
    private final RefundSettings settings;
    private final TransactionTemplate tx;
    private final Clock clock;

    public RefundService(
            PaymentRepository payments,
            PaymentAttemptRepository attempts,
            RefundRepository refunds,
            RefundIdempotencyRepository keys,
            RefundProcessor processor,
            RefundSettings settings,
            TransactionTemplate tx,
            Clock clock) {
        this.payments = payments;
        this.attempts = attempts;
        this.refunds = refunds;
        this.keys = keys;
        this.processor = processor;
        this.settings = settings;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * Deliberately not @Transactional: the provider is called between two short transactions, because a
     * transaction spanning it would hold a connection and the payment's lock for as long as the provider takes.
     */
    public RefundResult create(RefundCommand command) {
        UUID refundId = UUID.randomUUID();
        Instant now = clock.instant();
        RefundIdempotencyRecord claim =
                new RefundIdempotencyRecord(command.merchantId(), command.idempotencyKey(), command.fingerprint(), refundId, now);

        // Everything that decides whether this refund may exist happens in one transaction, under the
        // payment's row lock, so concurrent refunds of one payment queue up and each sees the others'
        // reservations. If anything is refused, the transaction rolls back and the key is released.
        Refund created = tx.execute(status -> {
            if (!keys.claim(claim)) {
                return null; // a repeat of an earlier request; answered below
            }
            Payment payment = payments.lockById(command.paymentId())
                    // Another merchant's payment looks exactly like one that does not exist.
                    .filter(candidate -> candidate.merchantId().equals(command.merchantId()))
                    .orElseThrow(() -> new PaymentNotFoundException(command.paymentId()));
            requireRefundable(payment, command.amount());
            String chargeReference = attempts.findApproval(payment.id())
                    .flatMap(PaymentAttempt::approvedReference)
                    .orElseThrow(() -> new IllegalStateException("no approved attempt recorded for payment " + payment.id()));

            Refund refund = Refund.create(refundId, payment, chargeReference, command.amount(), clock);
            // Leased to this request, so the worker leaves it alone while the first attempt is in flight.
            refunds.insertPending(refund, now.plus(settings.lease()));
            return refund;
        });

        if (created == null) {
            return replay(command);
        }
        return new RefundResult(processor.process(new ClaimedRefund(created, 1), now), true);
    }

    public Refund get(UUID refundId) {
        return refunds.findById(refundId).orElseThrow(() -> new RefundNotFoundException(refundId));
    }

    public List<Refund> listFor(UUID paymentId) {
        payments.findById(paymentId).orElseThrow(() -> new PaymentNotFoundException(paymentId));
        return refunds.findByPaymentId(paymentId);
    }

    private void requireRefundable(Payment payment, Money amount) {
        if (payment.status() != PaymentStatus.SUCCEEDED) {
            throw new RefundNotAllowedException(
                    "payment is %s; only a succeeded payment can be refunded".formatted(payment.status()));
        }
        long refundable = payment.amount().paise() - refunds.reservedFor(payment.id());
        if (amount.paise() > refundable) {
            throw new RefundNotAllowedException("a refund of %s exceeds the %s still refundable on this payment"
                    .formatted(amount, Money.ofPaise(refundable)));
        }
    }

    private RefundResult replay(RefundCommand command) {
        RefundIdempotencyRecord existing = keys.find(command.merchantId(), command.idempotencyKey())
                .orElseThrow(() -> new IllegalStateException("idempotency key reported as used but not found"));
        if (!existing.requestHash().equals(command.fingerprint())) {
            throw new IdempotencyKeyMismatchException();
        }
        Refund refund = refunds.findById(existing.refundId())
                .orElseThrow(() -> new IllegalStateException("idempotency key points at a missing refund"));
        // Whatever state it is in now is the honest answer; a pending refund is a normal state, not an error.
        return new RefundResult(refund, false);
    }
}