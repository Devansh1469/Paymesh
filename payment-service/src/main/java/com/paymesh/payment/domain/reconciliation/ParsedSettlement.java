package com.paymesh.payment.domain.reconciliation;

import com.paymesh.common.money.Money;
import java.time.Instant;
import java.util.List;

/** A settlement file that passed every check. Nothing that is not valid is ever represented by one of these. */
public record ParsedSettlement(
        String provider,
        Instant windowFrom,
        Instant windowTo,
        Instant generatedAt,
        List<SettlementLine> lines,
        Money chargeTotal,
        Money refundTotal) {

    public ParsedSettlement {
        lines = List.copyOf(lines);
    }
}