package com.paymesh.payment.domain.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentValidationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RefundTest {

    private static final Clock T0 = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);
    private static final Clock T1 = Clock.fixed(Instant.parse("2026-01-01T10:00:05Z"), ZoneOffset.UTC);

    private final Payment paid =
            Payment.create("merchant-1", Money.ofRupees(499), PaymentMethod.UPI, T0).startProcessing(T0).succeed("alpha", T0);

    private Refund pending(long paise) {
        return Refund.create(UUID.randomUUID(), paid, "charge-ref", Money.ofPaise(paise), T0);
    }

    @Test
    void startsPendingWithTheProviderAndChargeReferenceTakenFromThePayment() {
        Refund refund = pending(10_000);

        assertThat(refund.status()).isEqualTo(RefundStatus.PENDING);
        assertThat(refund.provider()).isEqualTo("alpha");
        assertThat(refund.merchantId()).isEqualTo("merchant-1");
        assertThat(refund.chargeReference()).isEqualTo("charge-ref");
        assertThat(refund.pspReference()).isNull();
        assertThat(refund.feeRefund()).isNull();
    }

    @Test
    void succeedingRecordsTheProviderReferenceAndTheFeeShare() {
        Refund done = pending(10_000).succeed("refund-ref", Money.ofPaise(200), T1);

        assertThat(done.status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(done.pspReference()).isEqualTo("refund-ref");
        assertThat(done.feeRefund()).isEqualTo(Money.ofPaise(200));
        assertThat(done.updatedAt()).isEqualTo(T1.instant());
        assertThat(done.createdAt()).isEqualTo(T0.instant());
    }

    @Test
    void failingRecordsTheReason() {
        Refund failed = pending(10_000).fail("refused by alpha: EXCEEDS_CHARGE", T1);

        assertThat(failed.status()).isEqualTo(RefundStatus.FAILED);
        assertThat(failed.failureReason()).contains("EXCEEDS_CHARGE");
    }

    @Test
    void aTransitionLeavesTheOriginalUntouched() {
        Refund original = pending(10_000);

        original.fail("nope", T1);

        assertThat(original.status()).isEqualTo(RefundStatus.PENDING);
    }

    @Test
    void aSettledRefundCannotChangeAgain() {
        Refund succeeded = pending(10_000).succeed("refund-ref", Money.ofPaise(0), T1);

        assertThatThrownBy(() -> succeeded.fail("too late", T1)).isInstanceOf(IllegalRefundTransitionException.class);
        assertThatThrownBy(() -> succeeded.succeed("again", Money.ofPaise(0), T1)).isInstanceOf(IllegalRefundTransitionException.class);
    }

    @Test
    void aVeryLongReasonIsCappedToWhatStorageAllows() {
        assertThat(pending(100).fail("x".repeat(1_000), T1).failureReason()).hasSize(255);
    }

    @Test
    void onlyASucceededPaymentCanBeRefunded() {
        Payment processing = Payment.create("merchant-1", Money.ofRupees(1), PaymentMethod.UPI, T0).startProcessing(T0);

        assertThatThrownBy(() -> Refund.create(UUID.randomUUID(), processing, "charge-ref", Money.ofPaise(1), T0))
                .isInstanceOf(PaymentValidationException.class);
    }

    @Test
    void rejectsAZeroAmount() {
        assertThatThrownBy(() -> pending(0)).isInstanceOf(PaymentValidationException.class);
    }

    @Test
    void rejectsAFeeShareLargerThanTheRefund() {
        assertThatThrownBy(() -> pending(100).succeed("refund-ref", Money.ofPaise(101), T1))
                .isInstanceOf(PaymentValidationException.class);
    }

    @Test
    void rejectsInconsistentStoredState() {
        Instant at = T0.instant();
        // SUCCEEDED without a provider reference or a fee share.
        assertThatThrownBy(() -> new Refund(UUID.randomUUID(), paid.id(), "m", "alpha", "c", Money.ofPaise(1),
                        RefundStatus.SUCCEEDED, null, null, null, at, at))
                .isInstanceOf(PaymentValidationException.class);
        // FAILED without a reason.
        assertThatThrownBy(() -> new Refund(UUID.randomUUID(), paid.id(), "m", "alpha", "c", Money.ofPaise(1),
                        RefundStatus.FAILED, null, null, null, at, at))
                .isInstanceOf(PaymentValidationException.class);
        // PENDING that already carries a failure reason.
        assertThatThrownBy(() -> new Refund(UUID.randomUUID(), paid.id(), "m", "alpha", "c", Money.ofPaise(1),
                        RefundStatus.PENDING, null, null, "reason", at, at))
                .isInstanceOf(PaymentValidationException.class);
    }

    @Test
    void onlyPendingRefundsCanMove() {
        assertThat(RefundStatus.PENDING.canTransitionTo(RefundStatus.SUCCEEDED)).isTrue();
        assertThat(RefundStatus.PENDING.canTransitionTo(RefundStatus.FAILED)).isTrue();
        assertThat(RefundStatus.PENDING.canTransitionTo(RefundStatus.PENDING)).isFalse();
        assertThat(RefundStatus.SUCCEEDED.canTransitionTo(RefundStatus.FAILED)).isFalse();
        assertThat(RefundStatus.FAILED.canTransitionTo(RefundStatus.SUCCEEDED)).isFalse();
        assertThat(RefundStatus.PENDING.isTerminal()).isFalse();
        assertThat(RefundStatus.SUCCEEDED.isTerminal()).isTrue();
    }
}