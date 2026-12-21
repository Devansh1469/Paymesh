package com.paymesh.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentTest {

    private static final Clock T0 = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);
    private static final Clock T1 = Clock.fixed(Instant.parse("2026-01-01T10:00:05Z"), ZoneOffset.UTC);

    private static Payment created() {
        return Payment.create("merchant-1", Money.ofRupees(499), PaymentMethod.UPI, T0);
    }

    @Test
    void startsInCreated() {
        Payment payment = created();

        assertThat(payment.status()).isEqualTo(PaymentStatus.CREATED);
        assertThat(payment.createdAt()).isEqualTo(payment.updatedAt());
    }

    @Test
    void happyPathEndsSucceededWithTheProviderRecorded() {
        Payment done = created().startProcessing(T0).succeed("alpha", T1);

        assertThat(done.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(done.provider()).isEqualTo("alpha");
        assertThat(done.updatedAt()).isEqualTo(T1.instant());
        assertThat(done.createdAt()).isEqualTo(T0.instant());
    }

    @Test
    void failurePathRecordsTheReason() {
        Payment failed = created().startProcessing(T0).fail("all providers unavailable", T1);

        assertThat(failed.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failed.failureReason()).isEqualTo("all providers unavailable");
    }

    @Test
    void transitionLeavesTheOriginalUntouched() {
        Payment original = created();

        original.startProcessing(T1);

        assertThat(original.status()).isEqualTo(PaymentStatus.CREATED);
    }

    @Test
    void cannotSucceedWithoutProcessing() {
        assertThatThrownBy(() -> created().succeed("alpha", T1))
                .isInstanceOf(IllegalPaymentTransitionException.class);
    }

    @Test
    void cannotStartProcessingTwice() {
        Payment processing = created().startProcessing(T0);

        assertThatThrownBy(() -> processing.startProcessing(T1))
                .isInstanceOf(IllegalPaymentTransitionException.class);
    }

    @Test
    void terminalStatesCannotChange() {
        Payment succeeded = created().startProcessing(T0).succeed("alpha", T1);

        assertThatThrownBy(() -> succeeded.fail("too late", T1)).isInstanceOf(IllegalPaymentTransitionException.class);
    }

    @Test
    void rejectsZeroAmount() {
        assertThatThrownBy(() -> Payment.create("merchant-1", Money.ZERO, PaymentMethod.UPI, T0))
                .isInstanceOf(PaymentValidationException.class);
    }

    @Test
    void rejectsBlankMerchant() {
        assertThatThrownBy(() -> Payment.create(" ", Money.ofRupees(1), PaymentMethod.UPI, T0))
                .isInstanceOf(PaymentValidationException.class);
    }

    @Test
    void rejectsASucceededPaymentWithoutAProvider() {
        assertThatThrownBy(() -> new Payment(UUID.randomUUID(), "m", Money.ofRupees(1), PaymentMethod.UPI,
                        PaymentStatus.SUCCEEDED, null, null, T0.instant(), T0.instant()))
                .isInstanceOf(PaymentValidationException.class);
    }
}