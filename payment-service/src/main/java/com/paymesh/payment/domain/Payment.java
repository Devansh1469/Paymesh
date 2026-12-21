package com.paymesh.payment.domain;

import com.paymesh.common.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Aggregate root. Immutable: a transition returns a new instance, so a payment can never be
 * observed half-updated, and the old value stays valid for optimistic-locking comparisons.
 */
public record Payment(
        UUID id,
        String merchantId,
        Money amount,
        PaymentMethod method,
        PaymentStatus status,
        String provider,
        String failureReason,
        Instant createdAt,
        Instant updatedAt) {

    private static final int MAX_MERCHANT_ID_LENGTH = 64;

    public Payment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (merchantId == null || merchantId.isBlank() || merchantId.length() > MAX_MERCHANT_ID_LENGTH) {
            throw new PaymentValidationException("merchantId must be 1-" + MAX_MERCHANT_ID_LENGTH + " characters");
        }
        if (amount.paise() == 0) {
            throw new PaymentValidationException("amount must be greater than zero");
        }
        // Each of these fields is meaningful in exactly one state. Checking here also rejects
        // inconsistent rows loaded from storage, not only bad transitions.
        if ((status == PaymentStatus.SUCCEEDED) != (provider != null)) {
            throw new PaymentValidationException("provider must be set exactly when the payment has succeeded");
        }
        if ((status == PaymentStatus.FAILED) != (failureReason != null)) {
            throw new PaymentValidationException("failureReason must be set exactly when the payment has failed");
        }
    }

    public static Payment create(String merchantId, Money amount, PaymentMethod method, Clock clock) {
        Instant now = clock.instant();
        return new Payment(
                UUID.randomUUID(), merchantId, amount, method, PaymentStatus.CREATED, null, null, now, now);
    }

    public Payment startProcessing(Clock clock) {
        return transition(PaymentStatus.PROCESSING, null, null, clock);
    }

    public Payment succeed(String provider, Clock clock) {
        return transition(PaymentStatus.SUCCEEDED, provider, null, clock);
    }

    private static final int MAX_REASON_LENGTH = 255;

    public Payment fail(String reason, Clock clock) {
        return transition(PaymentStatus.FAILED, null, truncate(reason), clock);
    }

    private static String truncate(String text) {
        return text == null || text.length() <= MAX_REASON_LENGTH ? text : text.substring(0, MAX_REASON_LENGTH);
    }

    private Payment transition(PaymentStatus target, String provider, String reason, Clock clock) {
        if (!status.canTransitionTo(target)) {
            throw new IllegalPaymentTransitionException(status, target);
        }
        return new Payment(
                id, merchantId, amount, method, target, provider, reason, createdAt, clock.instant());
    }
}