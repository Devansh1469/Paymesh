package com.paymesh.payment.domain.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import java.time.Clock;
import org.junit.jupiter.api.Test;

class ChargeOutcomeTest {

    @Test
    void onlyUnavailableTriggersFailover() {
        assertThat(new ChargeOutcome.Unavailable("timeout").shouldFailOver()).isTrue();
        assertThat(new ChargeOutcome.Declined("insufficient funds").shouldFailOver()).isFalse();
        assertThat(new ChargeOutcome.Approved("ref").shouldFailOver()).isFalse();
    }

    @Test
    void attemptReferenceCombinesPaymentAndAttemptNumber() {
        Payment payment = Payment.create("m-1", Money.ofRupees(10), PaymentMethod.CARD, Clock.systemUTC());

        ChargeRequest request = ChargeRequest.forAttempt(payment, 2);

        assertThat(request.reference()).isEqualTo(payment.id() + ":2");
    }
}