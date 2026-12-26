package com.paymesh.payment.application.routing;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import java.util.List;

/**
 * Removes providers that currently refuse calls (open circuit), keeping the order the wrapped
 * selector chose. If nothing is left the list is empty and the payment fails immediately,
 * which is better than spending attempts on providers known to be down.
 */
public final class HealthFilteringSelector implements ProviderSelector {

    private final ProviderSelector delegate;

    public HealthFilteringSelector(ProviderSelector delegate) {
        this.delegate = delegate;
    }

    @Override
    public List<PaymentProvider> candidates(Payment payment) {
        return delegate.candidates(payment).stream().filter(PaymentProvider::isAvailable).toList();
    }
}