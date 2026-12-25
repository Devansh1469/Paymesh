package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.MutableClock;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.routing.ProviderScorer;
import com.paymesh.payment.domain.routing.ProviderStats;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
import com.paymesh.payment.domain.routing.ProviderWindows;
import com.paymesh.payment.domain.routing.ScoringPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class AdaptiveProviderSelectorTest {

    private static final class FakeStore implements ProviderStatsStore {
        Map<String, ProviderWindows> windows = new HashMap<>();
        boolean failing;
        int reads;

        @Override
        public void record(String provider, boolean answered, long latencyMillis) {}

        @Override
        public Map<String, ProviderWindows> read(Collection<String> providers) {
            reads++;
            if (failing) {
                throw new IllegalStateException("redis down");
            }
            return windows;
        }
    }

    private static final int TRIALS = 3_000;

    private final PaymentProvider alpha = ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("a"));
    private final PaymentProvider bravo = ScriptedProvider.returning("bravo", new ChargeOutcome.Approved("b"));
    private final PaymentProvider charlie = ScriptedProvider.returning("charlie", new ChargeOutcome.Approved("c"));

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final CooldownGate gate = new CooldownGate(clock, Duration.ofSeconds(5));
    private final FakeStore store = new FakeStore();
    private final AdaptiveProviderSelector selector = new AdaptiveProviderSelector(
            List.of(alpha, bravo, charlie),
            store,
            new ProviderScorer(new ScoringPolicy(10, 4, 500, 0.01)),
            new Random(11),
            gate);
    private final Payment payment =
            Payment.create("m-1", Money.ofRupees(499), PaymentMethod.UPI, Clock.systemUTC());

    private static ProviderWindows window(long answered, long unavailable, long averageLatency) {
        ProviderStats stats = new ProviderStats(answered, unavailable, (answered + unavailable) * averageLatency);
        return new ProviderWindows(stats, stats);
    }

    private int timesFirst(PaymentProvider provider) {
        int count = 0;
        for (int i = 0; i < TRIALS; i++) {
            if (selector.candidates(payment).get(0) == provider) {
                count++;
            }
        }
        return count;
    }

    @Test
    void everyProviderIsAlwaysOfferedExactlyOnce() {
        store.windows.put("alpha", window(4, 16, 100)); // badly degraded, and still not excluded

        for (int i = 0; i < 200; i++) {
            assertThat(selector.candidates(payment)).containsExactlyInAnyOrder(alpha, bravo, charlie);
        }
    }

    @Test
    void aDegradedProviderIsRarelyTriedFirst() {
        store.windows.put("alpha", window(4, 16, 100));
        store.windows.put("bravo", window(100, 0, 100));
        store.windows.put("charlie", window(100, 0, 100));

        // Expected about 0.6% (floor score against two healthy providers), so about 18 in 3,000.
        assertThat(timesFirst(alpha)).isLessThan(80);
    }

    @Test
    void aDegradedProviderStillGetsProbeTraffic() {
        store.windows.put("alpha", window(0, 100, 100));
        store.windows.put("bravo", window(100, 0, 100));
        store.windows.put("charlie", window(100, 0, 100));

        // The floor score is what lets a recovered provider be noticed.
        assertThat(timesFirst(alpha)).isPositive();
    }

    @Test
    void equallyHealthyProvidersShareTheTrafficEvenly() {
        for (String name : List.of("alpha", "bravo", "charlie")) {
            store.windows.put(name, window(100, 0, 100));
        }

        assertThat(timesFirst(alpha)).isBetween(850, 1_150);
        assertThat(timesFirst(bravo)).isBetween(850, 1_150);
        assertThat(timesFirst(charlie)).isBetween(850, 1_150);
    }

    @Test
    void aProviderWithoutStatisticsIsStillOffered() {
        // The store knows nothing about any of them.
        assertThat(selector.candidates(payment)).containsExactlyInAnyOrder(alpha, bravo, charlie);
    }

    @Test
    void whenTheStoreFailsTheConfiguredOrderIsUsedAndTheStoreIsLeftAloneDuringTheCooldown() {
        store.failing = true;

        assertThat(selector.candidates(payment)).containsExactly(alpha, bravo, charlie);
        assertThat(selector.candidates(payment)).containsExactly(alpha, bravo, charlie);
        assertThat(selector.candidates(payment)).containsExactly(alpha, bravo, charlie);
        assertThat(store.reads).isEqualTo(1);

        clock.advance(Duration.ofSeconds(5));
        store.failing = false;

        selector.candidates(payment); // the probe succeeds, so the gate reopens
        selector.candidates(payment);
        assertThat(store.reads).isEqualTo(3);
    }
}