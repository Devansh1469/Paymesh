package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MeteredProviderTest {

    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final ChargeRequest request = new ChargeRequest("ref", UUID.randomUUID(), Money.ofRupees(1), PaymentMethod.UPI);

    private double calls(String outcome) {
        return registry.get("paymesh.provider.calls").tag("provider", "alpha").tag("outcome", outcome).counter().count();
    }

    private long timed() {
        return registry.get("paymesh.provider.latency").tag("provider", "alpha").timer().count();
    }

    @Test
    void everySeriesExistsBeforeTheFirstCall() {
        new MeteredProvider(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("r")), registry);

        assertThat(calls("approved")).isZero();
        assertThat(calls("declined")).isZero();
        assertThat(calls("unavailable")).isZero();
        assertThat(timed()).isZero();
    }

    @Test
    void countsEachOutcomeSeparatelyAndTimesEveryCall() {
        PaymentProviderFactory.charge(registry, new ChargeOutcome.Approved("r"), request, 2);
        PaymentProviderFactory.charge(registry, new ChargeOutcome.Declined("NO_FUNDS"), request, 1);
        PaymentProviderFactory.charge(registry, new ChargeOutcome.Unavailable("HTTP 503"), request, 3);

        assertThat(calls("approved")).isEqualTo(2);
        assertThat(calls("declined")).isEqualTo(1);
        assertThat(calls("unavailable")).isEqualTo(3);
        assertThat(timed()).isEqualTo(6);
    }

    @Test
    void theOutcomeIsReturnedUnchanged() {
        ChargeOutcome outcome = new ChargeOutcome.Approved("r");

        MeteredProvider provider = new MeteredProvider(ScriptedProvider.returning("alpha", outcome), registry);

        assertThat(provider.charge(request)).isSameAs(outcome);
    }

    @Test
    void aProviderThatThrowsIsCountedAsUnavailableAndTheExceptionPropagates() {
        MeteredProvider provider = new MeteredProvider(new ScriptedProvider("alpha", () -> {
            throw new IllegalStateException("adapter bug");
        }), registry);

        assertThatThrownBy(() -> provider.charge(request)).isInstanceOf(IllegalStateException.class);

        assertThat(calls("unavailable")).isEqualTo(1);
        assertThat(timed()).isEqualTo(1);
    }

    @Test
    void reportsTheDelegatesNameAndAvailability() {
        MeteredProvider provider = new MeteredProvider(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("r")), registry);

        assertThat(provider.name()).isEqualTo("alpha");
        assertThat(provider.isAvailable()).isTrue();
    }

    /** One metered provider per call batch, sharing the test's registry. */
    private static final class PaymentProviderFactory {
        static void charge(MeterRegistry registry, ChargeOutcome outcome, ChargeRequest request, int times) {
            MeteredProvider provider = new MeteredProvider(ScriptedProvider.returning("alpha", outcome), registry);
            for (int i = 0; i < times; i++) {
                provider.charge(request);
            }
        }
    }

        private final RefundRequest refundRequest =
            new RefundRequest("refund-1", UUID.randomUUID(), "sim_charge_1", Money.ofRupees(1));

    private double refunds(String outcome) {
        return registry.get("paymesh.provider.refunds").tag("provider", "alpha").tag("outcome", outcome).counter().count();
    }

    @Test
    void refundSeriesExistBeforeTheFirstRefund() {
        new MeteredProvider(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("r")), registry);

        assertThat(refunds("refunded")).isZero();
        assertThat(refunds("rejected")).isZero();
        assertThat(refunds("unavailable")).isZero();
    }

    @Test
    void countsEachRefundOutcomeSeparatelyAndReturnsItUnchanged() {
        RefundOutcome refunded = new RefundOutcome.Refunded("simref_1");
        MeteredProvider provider = new MeteredProvider(
                ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("r")).refundingWith(refunded), registry);

        assertThat(provider.refund(refundRequest)).isSameAs(refunded);
        provider.refund(refundRequest);

        assertThat(refunds("refunded")).isEqualTo(2);
        assertThat(refunds("rejected")).isZero();
    }

        @Test
    void aRefundThatThrowsIsCountedAsUnavailableAndTheExceptionPropagates() {
        MeteredProvider provider = new MeteredProvider(new ThrowingRefundProvider(), registry);

        assertThatThrownBy(() -> provider.refund(refundRequest)).isInstanceOf(IllegalStateException.class);

        assertThat(refunds("unavailable")).isEqualTo(1);
    }

    private static final class ThrowingRefundProvider implements com.paymesh.payment.domain.provider.PaymentProvider {
        @Override
        public String name() {
            return "alpha";
        }

        @Override
        public ChargeOutcome charge(ChargeRequest request) {
            return new ChargeOutcome.Approved("r");
        }

        @Override
        public RefundOutcome refund(RefundRequest request) {
            throw new IllegalStateException("adapter bug");
        }
    }
}