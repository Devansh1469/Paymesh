package com.paymesh.payment.application.webhook;

import com.paymesh.payment.domain.webhook.DeliveryBackoff;
import java.time.Duration;

public record WebhookDeliverySettings(
        Duration lease, int batchSize, int perEndpointConcurrency, Duration giveUpAfter, DeliveryBackoff backoff) {}