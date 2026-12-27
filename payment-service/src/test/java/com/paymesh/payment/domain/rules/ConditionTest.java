package com.paymesh.payment.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConditionTest {

    private static Payment payment(String merchant, long paise, PaymentMethod method) {
        return Payment.create(merchant, Money.ofPaise(paise), method, Clock.systemUTC());
    }

    private final Payment upi500 = payment("m-1", 50_000, PaymentMethod.UPI);

    @Test
    void alwaysMatchesEverything() {
        assertThat(Condition.always().matches(upi500)).isTrue();
    }

    @Test
    void matchesAMerchant() {
        assertThat(Condition.merchantIs("m-1").matches(upi500)).isTrue();
        assertThat(Condition.merchantIs("m-2").matches(upi500)).isFalse();
    }

    @Test
    void matchesAMethod() {
        assertThat(Condition.methodIs(PaymentMethod.UPI).matches(upi500)).isTrue();
        assertThat(Condition.methodIs(PaymentMethod.CARD).matches(upi500)).isFalse();
    }

    @Test
    void amountBoundsAreInclusive() {
        assertThat(Condition.amountAtLeast(50_000).matches(upi500)).isTrue();
        assertThat(Condition.amountAtLeast(50_001).matches(upi500)).isFalse();
        assertThat(Condition.amountAtMost(50_000).matches(upi500)).isTrue();
        assertThat(Condition.amountAtMost(49_999).matches(upi500)).isFalse();
    }

    @Test
    void combinesWithAndOrAndNegate() {
        Condition upi = Condition.methodIs(PaymentMethod.UPI);
        Condition card = Condition.methodIs(PaymentMethod.CARD);
        Condition big = Condition.amountAtLeast(100_000);

        assertThat(upi.and(big).matches(upi500)).isFalse();
        assertThat(upi.or(card).matches(upi500)).isTrue();
        assertThat(card.or(big).matches(upi500)).isFalse();
        assertThat(card.negate().matches(upi500)).isTrue();
    }

    @Test
    void allOfNeedsEveryCondition() {
        Condition both = Condition.allOf(List.of(Condition.merchantIs("m-1"), Condition.methodIs(PaymentMethod.UPI)));
        Condition oneFails = Condition.allOf(List.of(Condition.merchantIs("m-1"), Condition.methodIs(PaymentMethod.CARD)));

        assertThat(both.matches(upi500)).isTrue();
        assertThat(oneFails.matches(upi500)).isFalse();
    }

    @Test
    void allOfNothingMatchesEverything() {
        assertThat(Condition.allOf(List.of()).matches(upi500)).isTrue();
    }
}