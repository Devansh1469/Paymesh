package com.paymesh.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentRefundedTest {

    private static final Instant AT = Instant.parse("2026-01-02T10:00:00Z");

    private static PaymentRefunded refund(long amount, long fee) {
        return PaymentRefunded.of(UUID.randomUUID(), UUID.randomUUID(), "merchant-1", "alpha", amount, fee, AT);
    }

    @Test
    void acceptsAFeeOfZero() {
        assertThat(refund(10_000, 0).feeRefundPaise()).isZero();
    }

    @Test
    void acceptsAFeeEqualToTheRefund() {
        assertThat(refund(100, 100).feeRefundPaise()).isEqualTo(100);
    }

    @Test
    void rejectsAZeroRefund() {
        assertThatThrownBy(() -> refund(0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAFeeAboveTheRefund() {
        assertThatThrownBy(() -> refund(100, 101)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsANegativeFee() {
        assertThatThrownBy(() -> refund(100, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsABlankMerchantOrProvider() {
        UUID refundId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        assertThatThrownBy(() -> PaymentRefunded.of(refundId, paymentId, " ", "alpha", 100, 0, AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PaymentRefunded.of(refundId, paymentId, "m", "", 100, 0, AT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAMissingRefundId() {
        assertThatThrownBy(() -> PaymentRefunded.of(null, UUID.randomUUID(), "m", "alpha", 100, 0, AT))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void theEventIdIsDerivedFromTheRefundSoAResendIsIdentical() {
        UUID refundId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        assertThat(PaymentRefunded.eventIdFor(refundId)).isEqualTo(PaymentRefunded.eventIdFor(refundId));
        assertThat(PaymentRefunded.of(refundId, paymentId, "m", "alpha", 100, 2, AT))
                .isEqualTo(PaymentRefunded.of(refundId, paymentId, "m", "alpha", 100, 2, AT));
    }

    @Test
    void twoRefundsOfTheSamePaymentAreDistinctEvents() {
        UUID paymentId = UUID.randomUUID();

        PaymentRefunded first = PaymentRefunded.of(UUID.randomUUID(), paymentId, "m", "alpha", 100, 2, AT);
        PaymentRefunded second = PaymentRefunded.of(UUID.randomUUID(), paymentId, "m", "alpha", 100, 2, AT);

        assertThat(first.eventId()).isNotEqualTo(second.eventId());
    }
}