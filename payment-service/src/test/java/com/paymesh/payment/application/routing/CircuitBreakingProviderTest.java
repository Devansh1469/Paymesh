package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.paymesh.common.money.Money;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class CircuitBreakingProviderTest {

    private static final ChargeOutcome APPROVED = new ChargeOutcome.Approved("ref");
    private static final ChargeOutcome UNAVAILABLE = new ChargeOutcome.Unavailable("HTTP 503");

    private final ChargeRequest request =
            new ChargeRequest("ref", UUID.randomUUID(), Money.ofRupees(1), PaymentMethod.UPI);

    /** Window of 4, opens at 50% failures, two probes while half-open. Opened breakers stay open until told otherwise. */
    private static CircuitBreaker breaker(boolean automaticReopen, Duration openFor) {
        return CircuitBreaker.of(
                "test-" + UUID.randomUUID(),
                CircuitBreakerConfig.custom()
                        .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                        .slidingWindowSize(4)
                        .minimumNumberOfCalls(4)
                        .failureRateThreshold(50)
                        .waitDurationInOpenState(openFor)
                        .permittedNumberOfCallsInHalfOpenState(2)
                        .automaticTransitionFromOpenToHalfOpenEnabled(automaticReopen)
                        .build());
    }

    private static CircuitBreaker breaker() {
        return breaker(false, Duration.ofMinutes(10));
    }

    private void call(CircuitBreakingProvider provider, int times) {
        for (int i = 0; i < times; i++) {
            provider.charge(request);
        }
    }

    @Test
    void passesOutcomesThroughWhileClosed() {
        CircuitBreakingProvider provider =
                new CircuitBreakingProvider(ScriptedProvider.returning("alpha", APPROVED), breaker());

        assertThat(provider.charge(request)).isSameAs(APPROVED);
        assertThat(provider.isAvailable()).isTrue();
    }

    @Test
    void declinesNeverOpenTheCircuit() {
        CircuitBreaker breaker = breaker();
        ScriptedProvider declining = ScriptedProvider.returning("alpha", new ChargeOutcome.Declined("NO_FUNDS"));
        CircuitBreakingProvider provider = new CircuitBreakingProvider(declining, breaker);

        call(provider, 20);

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(declining.calls()).isEqualTo(20);
    }

    @Test
    void aMixedWindowBelowTheThresholdStaysClosed() {
        CircuitBreaker breaker = breaker();
        int[] call = {0};
        ScriptedProvider mostlyFine = new ScriptedProvider("alpha", () -> ++call[0] == 4 ? UNAVAILABLE : APPROVED);

        call(new CircuitBreakingProvider(mostlyFine, breaker), 4);

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED); // 25% failed, threshold is 50%
    }

    @Test
    void opensWhenTheWindowFillsWithFailuresAndThenStopsCallingTheProvider() {
        CircuitBreaker breaker = breaker();
        ScriptedProvider down = ScriptedProvider.returning("alpha", UNAVAILABLE);
        CircuitBreakingProvider provider = new CircuitBreakingProvider(down, breaker);

        call(provider, 4);

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(provider.isAvailable()).isFalse();

        ChargeOutcome refused = provider.charge(request);

        assertThat(refused).isEqualTo(new ChargeOutcome.Unavailable("circuit open"));
        assertThat(down.calls()).isEqualTo(4); // the fifth call never reached the provider
    }

    @Test
    void aHalfOpenCircuitStaysAvailableSoProbesCanHappen() {
        CircuitBreaker breaker = breaker();
        CircuitBreakingProvider provider = new CircuitBreakingProvider(ScriptedProvider.returning("alpha", UNAVAILABLE), breaker);
        call(provider, 4);

        breaker.transitionToHalfOpenState();

        assertThat(provider.isAvailable()).isTrue();
    }

    @Test
    void successfulProbesCloseTheCircuit() {
        CircuitBreaker breaker = breaker();
        AtomicReference<ChargeOutcome> behaviour = new AtomicReference<>(UNAVAILABLE);
        CircuitBreakingProvider provider = new CircuitBreakingProvider(new ScriptedProvider("alpha", behaviour::get), breaker);
        call(provider, 4);
        behaviour.set(APPROVED);
        breaker.transitionToHalfOpenState();

        call(provider, 2);

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(provider.isAvailable()).isTrue();
    }

    @Test
    void failedProbesReopenTheCircuit() {
        CircuitBreaker breaker = breaker();
        CircuitBreakingProvider provider = new CircuitBreakingProvider(ScriptedProvider.returning("alpha", UNAVAILABLE), breaker);
        call(provider, 4);
        breaker.transitionToHalfOpenState();

        call(provider, 2);

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void aProviderThatThrowsCountsAsAFailureAndTheExceptionPropagates() {
        CircuitBreaker breaker = breaker();
        ScriptedProvider broken = new ScriptedProvider("alpha", () -> {
            throw new IllegalStateException("adapter bug");
        });
        CircuitBreakingProvider provider = new CircuitBreakingProvider(broken, breaker);

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> provider.charge(request)).isInstanceOf(IllegalStateException.class);
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void movesToHalfOpenOnItsOwnWhenNobodyIsCalling() {
        // This is the property that lets a provider recover even though routing no longer sends it traffic.
        CircuitBreaker breaker = breaker(true, Duration.ofMillis(200));
        CircuitBreakingProvider provider = new CircuitBreakingProvider(ScriptedProvider.returning("alpha", UNAVAILABLE), breaker);
        call(provider, 4);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        await().atMost(Duration.ofSeconds(5)).until(() -> breaker.getState() == CircuitBreaker.State.HALF_OPEN);

        assertThat(provider.isAvailable()).isTrue();
    }

    @Test
    void reportsTheDelegatesName() {
        assertThat(new CircuitBreakingProvider(ScriptedProvider.returning("bravo", APPROVED), breaker()).name())
                .isEqualTo("bravo");
    }

    private final RefundRequest refundRequest =
            new RefundRequest("refund-1", UUID.randomUUID(), "sim_charge_1", Money.ofRupees(1));

    @Test
    void refundsPassThroughWhileClosed() {
        RefundOutcome refunded = new RefundOutcome.Refunded("simref_1");
        CircuitBreakingProvider provider = new CircuitBreakingProvider(
                ScriptedProvider.returning("alpha", APPROVED).refundingWith(refunded), breaker());

        assertThat(provider.refund(refundRequest)).isSameAs(refunded);
    }

    @Test
    void aRefusedRefundIsNotAFailureAndNeverOpensTheCircuit() {
        CircuitBreaker breaker = breaker();
        ScriptedProvider refusing = ScriptedProvider.returning("alpha", APPROVED)
                .refundingWith(new RefundOutcome.Rejected("EXCEEDS_CHARGE"));
        CircuitBreakingProvider provider = new CircuitBreakingProvider(refusing, breaker);

        for (int i = 0; i < 20; i++) {
            provider.refund(refundRequest);
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(refusing.refundCalls()).isEqualTo(20);
    }

    @Test
    void unavailableRefundsOpenTheSameCircuitChargesUse() {
        CircuitBreaker breaker = breaker();
        ScriptedProvider down = ScriptedProvider.returning("alpha", APPROVED)
                .refundingWith(new RefundOutcome.Unavailable("HTTP 503"));
        CircuitBreakingProvider provider = new CircuitBreakingProvider(down, breaker);

        for (int i = 0; i < 4; i++) {
            provider.refund(refundRequest);
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        // Charges to the same provider are now refused too, without reaching it.
        assertThat(provider.charge(request)).isEqualTo(new ChargeOutcome.Unavailable("circuit open"));
        assertThat(down.calls()).isZero();
    }

    @Test
    void anOpenCircuitRefusesARefundWithoutCallingTheProvider() {
        CircuitBreaker breaker = breaker();
        ScriptedProvider provider = ScriptedProvider.returning("alpha", APPROVED)
                .refundingWith(new RefundOutcome.Refunded("simref_1"));
        breaker.transitionToOpenState();

        RefundOutcome outcome = new CircuitBreakingProvider(provider, breaker).refund(refundRequest);

        assertThat(outcome).isEqualTo(new RefundOutcome.Unavailable("circuit open"));
        assertThat(provider.refundCalls()).isZero();
    }
}