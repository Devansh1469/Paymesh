package com.paymesh.payment.domain.refund;

import java.time.Instant;

/** @param oldestPending when the longest-waiting pending refund was created, or null if none is waiting */
public record RefundStats(long pending, Instant oldestPending) {}