package com.paymesh.payment;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderDirectory;
import com.paymesh.payment.domain.provider.ProviderSelector;
import java.util.List;
import java.util.Optional;

/** Lets each test choose which providers the service sees, for charging and for refunding. */
public final class SwitchableProviderSelector implements ProviderSelector, ProviderDirectory {

    private volatile List<PaymentProvider> providers = List.of();

    public void use(PaymentProvider... providers) {
        this.providers = List.of(providers);
    }

    @Override
    public List<PaymentProvider> candidates(Payment payment) {
        return providers;
    }

    @Override
    public Optional<PaymentProvider> find(String name) {
        return providers.stream().filter(provider -> provider.name().equals(name)).findFirst();
    }

    @Override
    public List<PaymentProvider> all() {
        return providers;
    }
}