package com.paymesh.payment.domain.refund;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentStatus;
import com.paymesh.payment.domain.PaymentValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Aggregate root. Immutable, like Payment: a transition returns a new instance. The provider and the
 * provider's own charge reference are copied from the payment when the refund is created, because a
 * refund can only go back the way the money came in.
 */
public record Refund(
        UUID id,
        UUID paymentId,
        String merchantId,
        String provider,
        String chargeReference,
        Money amount,
        RefundStatus status,
        String pspReference,
        Money feeRefund,
        String failureReason,
        Instant createdAt,
        Instant updatedAt) {

    private static final int MAX_MERCHANT_ID_LENGTH = 64;
    private static final int MAX_PROVIDER_LENGTH = 32;
    private static final int MAX_REFERENCE_LENGTH = 128;
    private static final int MAX_REASON_LENGTH = 255;

    public Refund {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        requireText(merchantId, "merchantId", MAX_MERCHANT_ID_LENGTH);
        requireText(provider, "provider", MAX_PROVIDER_LENGTH);
        requireText(chargeReference, "chargeReference", MAX_REFERENCE_LENGTH);
        if (amount.paise() == 0) {
            throw new PaymentValidationException("refund amount must be greater than zero");
        }
        // Each of these fields is meaningful in exactly one state. Checking here also rejects
        // inconsistent rows loaded from storage, not only bad transitions.
        boolean succeeded = status == RefundStatus.SUCCEEDED;
        if (succeeded != (pspReference != null) || succeeded != (feeRefund != null)) {
            throw new PaymentValidationException("pspReference and feeRefund must be set exactly when the refund has succeeded");
        }
        if ((status == RefundStatus.FAILED) != (failureReason != null)) {
            throw new PaymentValidationException("failureReason must be set exactly when the refund has failed");
        }
        if (feeRefund != null && feeRefund.compareTo(amount) > 0) {
            throw new PaymentValidationException("the fee share cannot exceed the refund");
        }
    }

    public static Refund create(UUID id, Payment payment, String chargeReference, Money amount, Clock clock) {
        if (payment.status() != PaymentStatus.SUCCEEDED) {
            throw new PaymentValidationException("only a succeeded payment can be refunded");
        }
        Instant now = clock.instant();
        return new Refund(
                id, payment.id(), payment.merchantId(), payment.provider(), chargeReference, amount,
                RefundStatus.PENDING, null, null, null, now, now);
    }

    public Refund succeed(String pspReference, Money feeRefund, Clock clock) {
        return transition(RefundStatus.SUCCEEDED, pspReference, feeRefund, null, clock);
    }

    public Refund fail(String reason, Clock clock) {
        return transition(RefundStatus.FAILED, null, null, truncate(reason), clock);
    }

    private Refund transition(RefundStatus target, String pspReference, Money feeRefund, String reason, Clock clock) {
        if (!status.canTransitionTo(target)) {
            throw new IllegalRefundTransitionException(status, target);
        }
        return new Refund(
                id, paymentId, merchantId, provider, chargeReference, amount, target, pspReference, feeRefund,
                reason, createdAt, clock.instant());
    }

    private static String truncate(String text) {
        return text == null || text.length() <= MAX_REASON_LENGTH ? text : text.substring(0, MAX_REASON_LENGTH);
    }

    private static void requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new PaymentValidationException(field + " must be 1-" + maxLength + " characters");
        }
    }
}