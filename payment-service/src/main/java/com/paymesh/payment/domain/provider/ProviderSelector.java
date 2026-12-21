package com.paymesh.payment.domain.provider;

import com.paymesh.payment.domain.Payment;
import java.util.List;

/**
 * Routing strategy: which providers to try for a payment, best first. Today a fixed order;
 * Phase 2 replaces it with a selector driven by live success rates and circuit breakers.
 */
public interface ProviderSelector {

    List<PaymentProvider> candidates(Payment payment);
}