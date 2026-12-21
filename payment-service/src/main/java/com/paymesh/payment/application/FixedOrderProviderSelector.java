package com.paymesh.payment.application;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import java.util.List;

/** Always the same order. The baseline that adaptive routing will be measured against. */
public final class FixedOrderProviderSelector implements ProviderSelector {

    private final List<PaymentProvider> ordered;

    public FixedOrderProviderSelector(List<PaymentProvider> ordered) {
        this.ordered = List.copyOf(ordered);
    }

    @Override
    public List<PaymentProvider> candidates(Payment payment) {
        return ordered;
    }
}