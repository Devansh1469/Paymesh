package com.paymesh.payment.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.paymesh.payment.MutableClock;
import com.paymesh.payment.domain.reconciliation.BreakRepository;
import com.paymesh.payment.domain.reconciliation.BreakRepository.BreakStats;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ReconciliationGaugesTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-31T10:00:00Z"));
    private final BreakRepository breaks = mock(BreakRepository.class);
    private final MeterRegistry registry = new SimpleMeterRegistry();

    private double gauge(String name) {
        new ReconciliationGauges(breaks, clock).bindTo(registry);
        return registry.get(name).gauge().value();
    }

    @Test
    void reportsOpenBreaksTheAgeOfTheOldestAndTheLastRun() {
        when(breaks.stats()).thenReturn(new BreakStats(3, clock.instant().minusSeconds(7_200), clock.instant().minusSeconds(60)));

        assertThat(gauge("paymesh.reconciliation.breaks.open")).isEqualTo(3);
        assertThat(gauge("paymesh.reconciliation.oldest.open.break.age")).isEqualTo(7_200);
        assertThat(gauge("paymesh.reconciliation.last.run.timestamp")).isEqualTo(clock.instant().minusSeconds(60).getEpochSecond());
    }

    @Test
    void nothingOpenAndNoRunYetIsZeroAndNaNNotAnAlarm() {
        when(breaks.stats()).thenReturn(new BreakStats(0, null, null));

        assertThat(gauge("paymesh.reconciliation.breaks.open")).isZero();
        assertThat(gauge("paymesh.reconciliation.oldest.open.break.age")).isZero();
        assertThat(gauge("paymesh.reconciliation.last.run.timestamp")).isNaN();
    }

    @Test
    void aDatabaseFailureShowsAsNaNAndNeverAsZero() {
        when(breaks.stats()).thenThrow(new IllegalStateException("database down"));

        assertThat(gauge("paymesh.reconciliation.breaks.open")).isNaN();
    }
}