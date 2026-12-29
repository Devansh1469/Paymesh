package com.paymesh.payment.domain;

import com.paymesh.payment.domain.provider.ChargeOutcome;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.Optional;

/**
 * One call to one PSP. Kept for the audit trail and, later, for routing
 * statistics.
 */
public record PaymentAttempt(
        UUID paymentId,
        int attemptNumber,
        String provider,
        AttemptOutcome outcome,
        String detail,
        long latencyMillis,
        Instant createdAt) {

    private static final int MAX_DETAIL_LENGTH = 255;

    public PaymentAttempt {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(createdAt, "createdAt");
        // Detail text comes from outside (PSP replies, exception messages), so it is
        // capped.
        if (detail != null && detail.length() > MAX_DETAIL_LENGTH) {
            detail = detail.substring(0, MAX_DETAIL_LENGTH);
        }
    }

    public static PaymentAttempt of(
            UUID paymentId, int attemptNumber, String provider, ChargeOutcome outcome, long latencyMillis, Instant at) {
        return switch (outcome) {
            case ChargeOutcome.Approved a ->
                new PaymentAttempt(paymentId, attemptNumber, provider, AttemptOutcome.APPROVED, a.pspReference(),
                        latencyMillis, at);
            case ChargeOutcome.Declined d ->
                new PaymentAttempt(paymentId, attemptNumber, provider, AttemptOutcome.DECLINED, d.reason(),
                        latencyMillis, at);
            case ChargeOutcome.Unavailable u ->
                new PaymentAttempt(paymentId, attemptNumber, provider, AttemptOutcome.UNAVAILABLE, u.reason(),
                        latencyMillis, at);
        };
    }

    /**
     * For an approval, the detail is the provider's own reference for the charge:
     * what a refund must quote.
     */
    public Optional<String> approvedReference() {
        return outcome == AttemptOutcome.APPROVED ? Optional.ofNullable(detail) : Optional.empty();
    }
}