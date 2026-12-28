package com.paymesh.payment.domain.provider;

import com.paymesh.common.money.Money;
import java.util.Objects;
import java.util.UUID;

/**
 * Asks a provider to give money back. {@code reference} identifies this refund, so repeating the
 * request is safe at the provider. {@code chargeReference} is the provider's own reference for the
 * charge being refunded.
 */
public record RefundRequest(String reference, UUID paymentId, String chargeReference, Money amount) {

    public RefundRequest {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(chargeReference, "chargeReference");
        Objects.requireNonNull(amount, "amount");
        if (amount.paise() == 0) {
            throw new IllegalArgumentException("a refund must be for more than zero");
        }
    }
}