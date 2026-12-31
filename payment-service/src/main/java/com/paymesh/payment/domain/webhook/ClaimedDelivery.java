package com.paymesh.payment.domain.webhook;

import java.time.Instant;
import java.util.UUID;

/** A delivery leased for sending. {@code attempts} already counts the attempt this claim represents. */
public record ClaimedDelivery(
        long id,
        UUID eventId,
        WebhookEventType type,
        String payload,
        UUID endpointId,
        UUID paymentId,
        int attempts,
        Instant createdAt) {}