package com.paymesh.payment.domain.refund;

import java.time.Instant;
import java.util.UUID;

public record RefundIdempotencyRecord(String merchantId, String key, String requestHash, UUID refundId, Instant createdAt) {}