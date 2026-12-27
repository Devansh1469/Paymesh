package com.paymesh.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentCapturedTest {

    private static final Instant AT = Instant.parse("2026-01-01T10:00:00Z");

    private static PaymentCaptured event(long gross, long fee) {
        return PaymentCaptured.of(UUID.randomUUID(), "merchant-1", "alpha", gross, fee, AT);
    }

    @Test
    void acceptsAFeeOfZero() {
        assertThat(event(49_900, 0).feePaise()).isZero();
    }

    @Test
    void acceptsAFeeEqualToTheGrossAmount() {
        assertThat(event(100, 100).feePaise()).isEqualTo(100);
    }

    @Test
    void rejectsAZeroAmount() {
        assertThatThrownBy(() -> event(0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAFeeAboveTheGrossAmount() {
        assertThatThrownBy(() -> event(100, 101)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsANegativeFee() {
        assertThatThrownBy(() -> event(100, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsABlankMerchantOrProvider() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> PaymentCaptured.of(id, " ", "alpha", 100, 0, AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PaymentCaptured.of(id, "m", "", 100, 0, AT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAMissingPaymentId() {
        assertThatThrownBy(() -> PaymentCaptured.of(null, "m", "alpha", 100, 0, AT))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void theEventIdIsDerivedFromThePaymentSoAResendIsIdentical() {
        UUID payment = UUID.randomUUID();

        assertThat(PaymentCaptured.eventIdFor(payment)).isEqualTo(PaymentCaptured.eventIdFor(payment));
        assertThat(PaymentCaptured.eventIdFor(payment)).isNotEqualTo(PaymentCaptured.eventIdFor(UUID.randomUUID()));
        assertThat(PaymentCaptured.of(payment, "m", "alpha", 100, 0, AT))
                .isEqualTo(PaymentCaptured.of(payment, "m", "alpha", 100, 0, AT));
    }
}