package com.paymesh.payment.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.paymesh.payment.MutableClock;
import com.paymesh.payment.domain.refund.RefundRepository;
import com.paymesh.payment.domain.refund.RefundStats;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RefundQueueMetricsTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final RefundRepository refunds = mock(RefundRepository.class);
    private final MeterRegistry registry = new SimpleMeterRegistry();

    private void bind() {
        new RefundQueueMetrics(refunds, clock).bindTo(registry);
    }

    private double gauge(String name) {
        return registry.get(name).gauge().value();
    }

    @Test
    void reportsHowManyRefundsAreWaitingAndTheAgeOfTheOldest() {
        when(refunds.stats()).thenReturn(new RefundStats(3, clock.instant().minusSeconds(120)));
        bind();

        assertThat(gauge("paymesh.refunds.pending")).isEqualTo(3);
        assertThat(gauge("paymesh.refunds.oldest.pending.age")).isEqualTo(120);
    }

    @Test
    void noWaitingRefundsMeansNoAge() {
        when(refunds.stats()).thenReturn(new RefundStats(0, null));
        bind();

        assertThat(gauge("paymesh.refunds.oldest.pending.age")).isZero();
    }

    @Test
    void readsAreCachedForAFewSeconds() {
        when(refunds.stats()).thenReturn(new RefundStats(1, null));
        bind();

        gauge("paymesh.refunds.pending");
        gauge("paymesh.refunds.oldest.pending.age");
        verify(refunds, times(1)).stats();

        clock.advance(Duration.ofSeconds(6));
        gauge("paymesh.refunds.pending");
        verify(refunds, times(2)).stats();
    }

    @Test
    void aDatabaseFailureShowsAsNaNAndNeverAsZero() {
        when(refunds.stats()).thenThrow(new IllegalStateException("database down"));
        bind();

        assertThat(gauge("paymesh.refunds.pending")).isNaN();
        assertThat(gauge("paymesh.refunds.oldest.pending.age")).isNaN();
    }
}