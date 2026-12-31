package com.paymesh.payment.domain.webhook;

import java.util.UUID;

/** Everything one attempt sends. The body is the exact string that was signed. */
public record WebhookRequest(
        String url, String body, String signatureHeader, UUID eventId, WebhookEventType type, int attempt) {}