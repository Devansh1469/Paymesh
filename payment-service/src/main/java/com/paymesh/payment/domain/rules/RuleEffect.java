package com.paymesh.payment.domain.rules;

public enum RuleEffect {
    /** Move the provider to the front for matching payments. */
    PREFER,
    /** Remove the provider for matching payments. Beats PREFER on the same provider. */
    EXCLUDE
}