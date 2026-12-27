package com.paymesh.payment.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import java.time.Clock;
import org.junit.jupiter.api.Test;

class RuleCriteriaTest {

    private static Payment payment(String merchant, long paise, PaymentMethod method) {
        return Payment.create(merchant, Money.ofPaise(paise), method, Clock.systemUTC());
    }

    @Test
    void noCriteriaMatchesEveryPayment() {
        assertThat(RuleCriteria.ANY.condition().matches(payment("m-9", 1, PaymentMethod.NETBANKING))).isTrue();
    }

    @Test
    void everyGivenCriterionMustHold() {
        Condition condition = new RuleCriteria("m-1", PaymentMethod.UPI, 10_000L, 50_000L).condition();

        assertThat(condition.matches(payment("m-1", 30_000, PaymentMethod.UPI))).isTrue();
        assertThat(condition.matches(payment("m-2", 30_000, PaymentMethod.UPI))).isFalse(); // other merchant
        assertThat(condition.matches(payment("m-1", 30_000, PaymentMethod.CARD))).isFalse(); // other method
        assertThat(condition.matches(payment("m-1", 9_999, PaymentMethod.UPI))).isFalse(); // below the range
        assertThat(condition.matches(payment("m-1", 50_001, PaymentMethod.UPI))).isFalse(); // above the range
    }

    @Test
    void rejectsAnInvertedRange() {
        assertThatThrownBy(() -> new RuleCriteria(null, null, 500L, 100L)).isInstanceOf(RuleValidationException.class);
    }

    @Test
    void rejectsNegativeBounds() {
        assertThatThrownBy(() -> new RuleCriteria(null, null, -1L, null)).isInstanceOf(RuleValidationException.class);
        assertThatThrownBy(() -> new RuleCriteria(null, null, null, -1L)).isInstanceOf(RuleValidationException.class);
    }

    @Test
    void rejectsABlankMerchant() {
        assertThatThrownBy(() -> new RuleCriteria(" ", null, null, null)).isInstanceOf(RuleValidationException.class);
    }
}