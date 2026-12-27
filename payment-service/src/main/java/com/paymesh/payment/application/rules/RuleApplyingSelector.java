package com.paymesh.payment.application.rules;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import com.paymesh.payment.domain.rules.RuleEngine;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies routing rules to the order chosen by the wrapped selector. If the rules cannot be
 * read, the order passes through unchanged: rules refine routing, they are not a dependency.
 */
public final class RuleApplyingSelector implements ProviderSelector {

    private static final Logger log = LoggerFactory.getLogger(RuleApplyingSelector.class);

    private final ProviderSelector delegate;
    private final RuleSource rules;

    public RuleApplyingSelector(ProviderSelector delegate, RuleSource rules) {
        this.delegate = delegate;
        this.rules = rules;
    }

    @Override
    public List<PaymentProvider> candidates(Payment payment) {
        List<PaymentProvider> ordered = delegate.candidates(payment);
        try {
            return RuleEngine.apply(rules.activeRules(), payment, ordered, PaymentProvider::name);
        } catch (RuntimeException e) {
            log.error("routing rules could not be applied, using the unmodified order", e);
            return ordered;
        }
    }
}