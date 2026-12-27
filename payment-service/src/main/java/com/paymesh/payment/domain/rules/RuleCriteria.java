package com.paymesh.payment.domain.rules;

import com.paymesh.payment.domain.PaymentMethod;
import java.util.ArrayList;
import java.util.List;

/** Which payments a rule applies to. Every criterion is optional; all given ones must hold. */
public record RuleCriteria(String merchantId, PaymentMethod method, Long minAmountPaise, Long maxAmountPaise) {

    public static final RuleCriteria ANY = new RuleCriteria(null, null, null, null);

    private static final int MAX_MERCHANT_ID_LENGTH = 64;

    public RuleCriteria {
        if (merchantId != null && (merchantId.isBlank() || merchantId.length() > MAX_MERCHANT_ID_LENGTH)) {
            throw new RuleValidationException("merchantId must be 1-" + MAX_MERCHANT_ID_LENGTH + " characters");
        }
        if ((minAmountPaise != null && minAmountPaise < 0) || (maxAmountPaise != null && maxAmountPaise < 0)) {
            throw new RuleValidationException("amount bounds cannot be negative");
        }
        if (minAmountPaise != null && maxAmountPaise != null && minAmountPaise > maxAmountPaise) {
            throw new RuleValidationException("minAmountPaise cannot exceed maxAmountPaise");
        }
    }

    public Condition condition() {
        List<Condition> parts = new ArrayList<>();
        if (merchantId != null) {
            parts.add(Condition.merchantIs(merchantId));
        }
        if (method != null) {
            parts.add(Condition.methodIs(method));
        }
        if (minAmountPaise != null) {
            parts.add(Condition.amountAtLeast(minAmountPaise));
        }
        if (maxAmountPaise != null) {
            parts.add(Condition.amountAtMost(maxAmountPaise));
        }
        return Condition.allOf(parts);
    }
}