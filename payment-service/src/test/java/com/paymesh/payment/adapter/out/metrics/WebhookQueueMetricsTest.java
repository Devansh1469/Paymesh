package com.paymesh.payment.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.paymesh.payment.MutableClock;
import com.paymesh.payment.domain.webhook.DeliveryStats;
import com.paymesh.payment.domain.webhook.WebhookDeliveryRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class WebhookQueueMetricsTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final WebhookDeliveryRepository deliveries = mock(WebhookDeliveryRepository.class);
    private final MeterRegistry registry = new SimpleMeterRegistry();

    private void bind() {
        new WebhookQueueMetrics(deliveries, clock).bindTo(registry);
    }

    private double gauge(String name) {
        return registry.get(name).gauge().value();
    }

    @Test
    void reportsPendingAndDeadDeliveries() {
        when(deliveries.stats()).thenReturn(new DeliveryStats(4, 2, null));
        bind();

        assertThat(gauge("paymesh.webhooks.pending")).isEqualTo(4);
        assertThat(gauge("paymesh.webhooks.dead")).isEqualTo(2);
    }

    @Test
    void aDeliveryThatIsOverdueIsLag() {
        when(deliveries.stats()).thenReturn(new DeliveryStats(1, 0, clock.instant().minusSeconds(90)));
        bind();

        assertThat(gauge("paymesh.webhooks.oldest.due.lag")).isEqualTo(90);
    }

    @Test
    void waitingOutABackoffIsNotLag() {
        when(deliveries.stats()).thenReturn(new DeliveryStats(1, 0, clock.instant().plusSeconds(600)));
        bind();

        assertThat(gauge("paymesh.webhooks.oldest.due.lag")).isZero();
    }

    @Test
    void nothingPendingMeansNoLag() {
        when(deliveries.stats()).thenReturn(new DeliveryStats(0, 0, null));
        bind();

        assertThat(gauge("paymesh.webhooks.oldest.due.lag")).isZero();
    }

    @Test
    void readsAreCachedForAFewSeconds() {
        when(deliveries.stats()).thenReturn(new DeliveryStats(1, 0, null));
        bind();

        gauge("paymesh.webhooks.pending");
        gauge("paymesh.webhooks.dead");
        verify(deliveries, times(1)).stats();

        clock.advance(Duration.ofSeconds(6));
        gauge("paymesh.webhooks.pending");
        verify(deliveries, times(2)).stats();
    }

    @Test
    void aDatabaseFailureShowsAsNaNAndNeverAsZero() {
        when(deliveries.stats()).thenThrow(new IllegalStateException("database down"));
        bind();

        assertThat(gauge("paymesh.webhooks.pending")).isNaN();
        assertThat(gauge("paymesh.webhooks.oldest.due.lag")).isNaN();
    }
}