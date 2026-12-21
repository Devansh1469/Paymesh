package com.paymesh.payment.domain;

import java.time.Instant;
import java.util.UUID;

public record IdempotencyRecord(
        String merchantId, String key, String requestHash, UUID paymentId, Instant createdAt) {}