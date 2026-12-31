package com.paymesh.payment.domain.webhook;

/** PENDING deliveries are retried. DELIVERED and DEAD are final. */
public enum DeliveryStatus {
    PENDING,
    DELIVERED,
    DEAD
}