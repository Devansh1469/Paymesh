package com.paymesh.payment.domain.webhook;

import java.time.Instant;

/** @param earliestDue the earliest next-attempt time among pending deliveries, or null if none are pending */
public record DeliveryStats(long pending, long dead, Instant earliestDue) {}