package com.paymesh.payment.domain.reconciliation;

import com.paymesh.common.money.Money;
import java.time.Instant;
import java.util.UUID;

/** A stored settlement file. Its lines are read separately, because a file can have a hundred thousand of them. */
public record SettlementFile(
        UUID id,
        String provider,
        Instant windowFrom,
        Instant windowTo,
        Instant generatedAt,
        String checksum,
        int lineCount,
        Money chargeTotal,
        Money refundTotal,
        Instant importedAt) {}