package com.paymesh.payment.domain.provider;

import java.util.List;
import java.util.Optional;

/**
 * The providers this service can call, by name. Charges are routed by a {@link ProviderSelector};
 * a refund is not routed at all, it goes to the provider that captured the payment.
 */
public interface ProviderDirectory {

    Optional<PaymentProvider> find(String name);

    /** In the configured order. */
    List<PaymentProvider> all();
}