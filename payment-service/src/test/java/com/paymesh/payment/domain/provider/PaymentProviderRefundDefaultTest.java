package com.paymesh.payment.domain.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentProviderRefundDefaultTest {

    private static final PaymentProvider CHARGE_ONLY = new PaymentProvider() {
        @Override
        public String name() {
            return "legacy";
        }

        @Override
        public ChargeOutcome charge(ChargeRequest request) {
            return new ChargeOutcome.Approved("ref");
        }
    };

    @Test
    void aProviderThatDoesNotImplementRefundsRefusesThemForGoodAndSaysWhy() {
        RefundOutcome outcome = CHARGE_ONLY.refund(
                new RefundRequest("r-1", UUID.randomUUID(), "charge-1", Money.ofRupees(1)));

        assertThat(outcome).isInstanceOf(RefundOutcome.Rejected.class);
        assertThat(((RefundOutcome.Rejected) outcome).reason()).contains("legacy");
    }

    @Test
    void aRefundMustBeForMoreThanZero() {
        assertThatThrownBy(() -> new RefundRequest("r-1", UUID.randomUUID(), "charge-1", Money.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}