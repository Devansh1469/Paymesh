package com.paymesh.payment.domain.reconciliation;

import com.paymesh.common.money.Money;
import java.time.Instant;
import java.util.Objects;

/** One movement of money in a provider's file. {@code merchantReference} is ours, echoed back by the provider. */
public record SettlementLine(
        SettlementRecordType recordType,
        String merchantReference,
        String pspReference,
        Money amount,
        Instant occurredAt) {

    public SettlementLine {
        Objects.requireNonNull(recordType, "recordType");
        Objects.requireNonNull(merchantReference, "merchantReference");
        Objects.requireNonNull(pspReference, "pspReference");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (amount.paise() == 0) {
            throw new IllegalArgumentException("a settlement line must move more than zero");
        }
    }
}