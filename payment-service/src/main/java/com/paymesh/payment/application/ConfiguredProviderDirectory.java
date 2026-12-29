package com.paymesh.payment.application;

import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderDirectory;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ConfiguredProviderDirectory implements ProviderDirectory {

    private final List<PaymentProvider> ordered;
    private final Map<String, PaymentProvider> byName = new LinkedHashMap<>();

    public ConfiguredProviderDirectory(List<PaymentProvider> providers) {
        this.ordered = List.copyOf(providers);
        for (PaymentProvider provider : ordered) {
            if (byName.put(provider.name(), provider) != null) {
                throw new IllegalArgumentException("provider configured twice: " + provider.name());
            }
        }
    }

    @Override
    public Optional<PaymentProvider> find(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    @Override
    public List<PaymentProvider> all() {
        return ordered;
    }
}