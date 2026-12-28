package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.MutableClock;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.routing.ProviderScorer;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
import com.paymesh.payment.domain.routing.ProviderWindows;
import com.paymesh.payment.domain.routing.ScoringPolicy;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Health(Adaptive(Breaker(Recording(provider)))): the production chain, driven by a loop that
 * mimics PaymentService (walk the candidates, stop at the first provider that answers).
 */
class CircuitBreakerRoutingTest {

    private static final ChargeOutcome APPROVED = new ChargeOutcome.Approved("ref");
    private static final ChargeOutcome UNAVAILABLE = new ChargeOutcome.Unavailable("HTTP 503");
    private static final int PAYMENTS = 300;

    /** No statistics at all, so ranking is an even shuffle and only the breakers make the difference. */
    private static final class NoStatsStore implements ProviderStatsStore {
        @Override
        public void record(String provider, boolean answered, long latencyMillis) {}

        @Override
        public Map<String, ProviderWindows> read(Collection<String> providers) {
            return Map.of();
        }
    }

    private final AtomicReference<ChargeOutcome> alphaBehaviour = new AtomicReference<>(UNAVAILABLE);
    private final ScriptedProvider alpha = new ScriptedProvider("alpha", alphaBehaviour::get);
    private final ScriptedProvider bravo = ScriptedProvider.returning("bravo", APPROVED);
    private final ScriptedProvider charlie = ScriptedProvider.returning("charlie", APPROVED);

    private final CircuitBreaker alphaBreaker = CircuitBreaker.of(
            "alpha-" + UUID.randomUUID(),
            CircuitBreakerConfig.custom()
                    .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                    .slidingWindowSize(10)
                    .minimumNumberOfCalls(10)
                    .failureRateThreshold(50)
                    .waitDurationInOpenState(Duration.ofMinutes(10))
                    .permittedNumberOfCallsInHalfOpenState(3)
                    .automaticTransitionFromOpenToHalfOpenEnabled(false)
                    .build());

    private final HealthFilteringSelector selector;
    private final CircuitBreakingProvider alphaGuarded;
    private final Payment payment = Payment.create("m-1", Money.ofRupees(499), PaymentMethod.UPI, Clock.systemUTC());

    CircuitBreakerRoutingTest() {
        ProviderStatsStore stats = new NoStatsStore();
        CooldownGate gate = new CooldownGate(new MutableClock(Instant.parse("2026-01-01T10:00:00Z")), Duration.ofSeconds(5));
        alphaGuarded = new CircuitBreakingProvider(new StatsRecordingProvider(alpha, stats, gate), alphaBreaker);
        PaymentProvider bravoGuarded = new CircuitBreakingProvider(
                new StatsRecordingProvider(bravo, stats, gate), CircuitBreaker.ofDefaults("bravo-" + UUID.randomUUID()));
        PaymentProvider charlieGuarded = new CircuitBreakingProvider(
                new StatsRecordingProvider(charlie, stats, gate), CircuitBreaker.ofDefaults("charlie-" + UUID.randomUUID()));
        selector = new HealthFilteringSelector(new AdaptiveProviderSelector(
                List.of(alphaGuarded, bravoGuarded, charlieGuarded),
                stats,
                new ProviderScorer(new ScoringPolicy(10, 4, 500, 0.01)),
                new Random(3),
                gate));
    }

    /** Same loop as PaymentService: first provider that answers wins. Returns how many payments succeeded. */
    private int pay(int payments) {
        int succeeded = 0;
        ChargeRequest request = new ChargeRequest("ref", UUID.randomUUID(), Money.ofRupees(499), PaymentMethod.UPI);
        for (int i = 0; i < payments; i++) {
            for (PaymentProvider provider : selector.candidates(payment)) {
                if (!(provider.charge(request) instanceof ChargeOutcome.Unavailable)) {
                    succeeded++;
                    break;
                }
            }
        }
        return succeeded;
    }

    @Test
    void aDeadProviderStopsReceivingCallsOnceItsCircuitOpens() {
        int succeeded = pay(PAYMENTS);

        assertThat(succeeded).isEqualTo(PAYMENTS); // failover kept every payment alive
        assertThat(alphaBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(alpha.calls()).isEqualTo(10); // exactly the window it took to open, then nothing
        assertThat(selector.candidates(payment)).doesNotContain(alphaGuarded);
    }

    @Test
    void aRecoveredProviderIsProbedAndRejoins() {
        pay(PAYMENTS);
        assertThat(alphaBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int callsWhileOpen = alpha.calls();

        alphaBehaviour.set(APPROVED);
        alphaBreaker.transitionToHalfOpenState(); // what the open-duration timer does in production
        int succeeded = pay(200);

        assertThat(succeeded).isEqualTo(200);
        assertThat(alphaBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(alpha.calls()).isGreaterThan(callsWhileOpen); // it is receiving traffic again
        assertThat(selector.candidates(payment)).contains(alphaGuarded);
    }
    
}