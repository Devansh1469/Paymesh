package com.paymesh.payment.application.webhook;

import com.paymesh.payment.domain.webhook.WebhookEndpoint;

/** {@code secret} is shown to the merchant this once and is not recoverable afterwards. */
public record CreatedEndpoint(WebhookEndpoint endpoint, String secret) {}