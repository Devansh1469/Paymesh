package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.MutableClock;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
import com.paymesh.payment.domain.routing.ProviderWindows;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StatsRecordingProviderTest {

    private record Recorded(String provider, boolean answered) {}

    private static final class FakeStore implements ProviderStatsStore {
        final List<Recorded> records = new ArrayList<>();
        int recordCalls;
        boolean failing;

        @Override
        public void record(String provider, boolean answered, long latencyMillis) {
            recordCalls++;
            if (failing) {
                throw new IllegalStateException("redis down");
            }
            records.add(new Recorded(provider, answered));
        }

        @Override
        public Map<String, ProviderWindows> read(Collection<String> providers) {
            return Map.of();
        }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final CooldownGate gate = new CooldownGate(clock, Duration.ofSeconds(5));
    private final FakeStore store = new FakeStore();
    private final ChargeRequest request =
            new ChargeRequest("ref", UUID.randomUUID(), Money.ofRupees(1), PaymentMethod.UPI);

    private StatsRecordingProvider wrap(ScriptedProvider provider) {
        return new StatsRecordingProvider(provider, store, gate);
    }

    @Test
    void anApprovalCountsAsAnswered() {
        wrap(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("r"))).charge(request);

        assertThat(store.records).containsExactly(new Recorded("alpha", true));
    }

    @Test
    void aDeclineAlsoCountsAsAnswered() {
        wrap(ScriptedProvider.returning("alpha", new ChargeOutcome.Declined("NO_FUNDS"))).charge(request);

        assertThat(store.records).containsExactly(new Recorded("alpha", true));
    }

    @Test
    void unavailableCountsAgainstTheProvider() {
        wrap(ScriptedProvider.returning("alpha", new ChargeOutcome.Unavailable("HTTP 503"))).charge(request);

        assertThat(store.records).containsExactly(new Recorded("alpha", false));
    }

    @Test
    void theOutcomeIsReturnedUnchanged() {
        ChargeOutcome outcome = new ChargeOutcome.Approved("r");

        assertThat(wrap(ScriptedProvider.returning("alpha", outcome)).charge(request)).isSameAs(outcome);
    }

    @Test
    void aProviderThatThrowsIsRecordedAsFailedAndTheExceptionPropagates() {
        ScriptedProvider broken = new ScriptedProvider("alpha", () -> {
            throw new IllegalStateException("adapter bug");
        });

        assertThatThrownBy(() -> wrap(broken).charge(request)).isInstanceOf(IllegalStateException.class);
        assertThat(store.records).containsExactly(new Recorded("alpha", false));
    }

    @Test
    void aBrokenStoreNeverAffectsTheChargeAndIsLeftAloneDuringTheCooldown() {
        store.failing = true;
        StatsRecordingProvider provider = wrap(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("r")));

        assertThat(provider.charge(request)).isInstanceOf(ChargeOutcome.Approved.class);
        assertThat(provider.charge(request)).isInstanceOf(ChargeOutcome.Approved.class);
        assertThat(provider.charge(request)).isInstanceOf(ChargeOutcome.Approved.class);

        assertThat(store.recordCalls).isEqualTo(1); // one failed attempt, then the gate kept callers away
    }

    @Test
    void reportsTheDelegatesName() {
        assertThat(wrap(ScriptedProvider.returning("bravo", new ChargeOutcome.Approved("r"))).name())
                .isEqualTo("bravo");
    }

    @Test
    void refundsAreDelegatedAndNeverCountAsChargeStatistics() {
        RefundOutcome refunded = new RefundOutcome.Refunded("simref_1");
        ScriptedProvider provider = ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("r")).refundingWith(refunded);

        RefundOutcome outcome = wrap(provider).refund(
                new RefundRequest("refund-1", UUID.randomUUID(), "sim_charge_1", Money.ofRupees(1)));

        assertThat(outcome).isSameAs(refunded);
        assertThat(store.records).isEmpty();
        assertThat(store.recordCalls).isZero();
    }
}