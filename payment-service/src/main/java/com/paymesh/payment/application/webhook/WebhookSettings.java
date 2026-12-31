package com.paymesh.payment.application.webhook;

import java.time.Duration;

public record WebhookSettings(Duration defaultSecretOverlap, int maxEndpointsPerMerchant) {}