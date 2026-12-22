package com.paymesh.payment.domain.ledger;

import com.paymesh.common.money.Money;
import java.util.Objects;
import java.util.UUID;

/** A captured payment, in business terms. How it maps to ledger accounts is the adapter's concern. */
public record CaptureEntry(UUID paymentId, String provider, String merchantId, Money gross, Money fee) {

    public CaptureEntry {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(merchantId, "merchantId");
        Objects.requireNonNull(gross, "gross");
        Objects.requireNonNull(fee, "fee");
        if (fee.compareTo(gross) > 0) {
            throw new IllegalArgumentException("fee cannot exceed the gross amount");
        }
    }

    /** Deterministic, so every retry of this capture carries the same idempotency key. */
    public String reference() {
        return "payment:" + paymentId + ":capture";
    }

    public Money net() {
        return gross.minus(fee);
    }
}