package com.paymesh.payment.domain.rules;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import java.util.List;
import java.util.Objects;

/**
 * A predicate over a payment (specification pattern). Small conditions are combined into
 * larger ones, and every piece is trivial to test on its own.
 */
@FunctionalInterface
public interface Condition {

    boolean matches(Payment payment);

    default Condition and(Condition other) {
        Objects.requireNonNull(other, "other");
        return payment -> matches(payment) && other.matches(payment);
    }

    default Condition or(Condition other) {
        Objects.requireNonNull(other, "other");
        return payment -> matches(payment) || other.matches(payment);
    }

    default Condition negate() {
        return payment -> !matches(payment);
    }

    static Condition always() {
        return payment -> true;
    }

    static Condition merchantIs(String merchantId) {
        return payment -> payment.merchantId().equals(merchantId);
    }

    static Condition methodIs(PaymentMethod method) {
        return payment -> payment.method() == method;
    }

    /** Inclusive. */
    static Condition amountAtLeast(long paise) {
        return payment -> payment.amount().paise() >= paise;
    }

    /** Inclusive. */
    static Condition amountAtMost(long paise) {
        return payment -> payment.amount().paise() <= paise;
    }

    /** True only if every condition holds; an empty list matches everything. */
    static Condition allOf(List<Condition> conditions) {
        List<Condition> copy = List.copyOf(conditions);
        return payment -> copy.stream().allMatch(condition -> condition.matches(payment));
    }
}