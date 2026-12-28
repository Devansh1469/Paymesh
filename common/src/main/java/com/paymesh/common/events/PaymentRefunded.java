package com.paymesh.common.events;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Part of a captured payment was refunded. States what happened, in business terms: how much went
 * back to the customer, and how much of that the platform returned out of its fee. How it is booked
 * is the ledger's decision.
 *
 * <p>Contract version 1, with the same evolution rules as {@link PaymentCaptured}.
 */
public record PaymentRefunded(
        UUID eventId,
        UUID refundId,
        UUID paymentId,
        String merchantId,
        String provider,
        long refundPaise,
        long feeRefundPaise,
        Instant occurredAt) {

    private static final int MAX_MERCHANT_ID_LENGTH = 64;
    private static final int MAX_PROVIDER_LENGTH = 32;

    public PaymentRefunded {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(refundId, "refundId");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        requireText(merchantId, "merchantId", MAX_MERCHANT_ID_LENGTH);
        requireText(provider, "provider", MAX_PROVIDER_LENGTH);
        if (refundPaise <= 0) {
            throw new IllegalArgumentException("refundPaise must be positive");
        }
        if (feeRefundPaise < 0 || feeRefundPaise > refundPaise) {
            throw new IllegalArgumentException("feeRefundPaise must be between 0 and refundPaise");
        }
    }

    /** The normal way to build one: the id is derived from the refund, so a resend is byte-identical. */
    public static PaymentRefunded of(
            UUID refundId,
            UUID paymentId,
            String merchantId,
            String provider,
            long refundPaise,
            long feeRefundPaise,
            Instant occurredAt) {
        return new PaymentRefunded(
                eventIdFor(refundId), refundId, paymentId, merchantId, provider, refundPaise, feeRefundPaise, occurredAt);
    }

    public static UUID eventIdFor(UUID refundId) {
        return UUID.nameUUIDFromBytes(("PaymentRefunded:" + refundId).getBytes(StandardCharsets.UTF_8));
    }

    private static void requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(field + " must be 1-" + maxLength + " characters");
        }
    }
}