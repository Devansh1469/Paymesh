package com.paymesh.payment.domain.webhook;

import java.time.Instant;
import java.util.UUID;

/** What a merchant sees about one delivery of one event to one endpoint. */
public record DeliverySummary(
        long id,
        UUID eventId,
        WebhookEventType eventType,
        UUID endpointId,
        UUID paymentId,
        DeliveryStatus status,
        int attempts,
        Instant nextAttemptAt,
        Integer lastStatusCode,
        String lastError,
        Instant createdAt,
        Instant deliveredAt) {}