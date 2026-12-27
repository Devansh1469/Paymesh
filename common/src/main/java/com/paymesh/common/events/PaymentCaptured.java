package com.paymesh.common.events;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A payment was captured at a provider. States what happened, in business terms. How it is
 * booked (which accounts, which debits and credits) is the ledger's decision, never the sender's.
 *
 * <p>Contract version 1. Consumers ignore unknown fields, so fields may be added without a new
 * topic version. Removing or changing the meaning of a field is a breaking change.
 */
public record PaymentCaptured(
        UUID eventId,
        UUID paymentId,
        String merchantId,
        String provider,
        long grossPaise,
        long feePaise,
        Instant occurredAt) {

    private static final int MAX_MERCHANT_ID_LENGTH = 64;
    private static final int MAX_PROVIDER_LENGTH = 32;

    public PaymentCaptured {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        requireText(merchantId, "merchantId", MAX_MERCHANT_ID_LENGTH);
        requireText(provider, "provider", MAX_PROVIDER_LENGTH);
        if (grossPaise <= 0) {
            throw new IllegalArgumentException("grossPaise must be positive");
        }
        if (feePaise < 0 || feePaise > grossPaise) {
            throw new IllegalArgumentException("feePaise must be between 0 and grossPaise");
        }
    }

    /** The normal way to build one: the id is derived from the payment, so a resend is byte-identical. */
    public static PaymentCaptured of(
            UUID paymentId, String merchantId, String provider, long grossPaise, long feePaise, Instant occurredAt) {
        return new PaymentCaptured(
                eventIdFor(paymentId), paymentId, merchantId, provider, grossPaise, feePaise, occurredAt);
    }

    public static UUID eventIdFor(UUID paymentId) {
        return UUID.nameUUIDFromBytes(("PaymentCaptured:" + paymentId).getBytes(StandardCharsets.UTF_8));
    }

    private static void requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(field + " must be 1-" + maxLength + " characters");
        }
    }
}