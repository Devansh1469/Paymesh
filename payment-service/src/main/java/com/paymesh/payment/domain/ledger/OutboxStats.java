package com.paymesh.payment.domain.ledger;

import java.time.Instant;

/** @param oldestPending when the longest-waiting capture was queued, or null if none is waiting */
public record OutboxStats(long pending, long dead, Instant oldestPending) {}