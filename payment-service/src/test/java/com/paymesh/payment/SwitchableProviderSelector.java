package com.paymesh.payment;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import java.util.List;

/** Lets each test choose which providers the service sees. */
public final class SwitchableProviderSelector implements ProviderSelector {

    private volatile List<PaymentProvider> providers = List.of();

    public void use(PaymentProvider... providers) {
        this.providers = List.of(providers);
    }

    @Override
    public List<PaymentProvider> candidates(Payment payment) {
        return providers;
    }
}