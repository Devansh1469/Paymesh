package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.domain.webhook.DeliveryStats;
import com.paymesh.payment.domain.webhook.WebhookDeliveryRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.ToDoubleFunction;
import org.springframework.stereotype.Component;

/**
 * Publishes how many webhook deliveries are waiting, how many gave up, and how far behind the worker is.
 * "Behind" means a delivery is overdue: waiting out a retry backoff is normal and is not lag.
 */
@Component
class WebhookQueueMetrics implements MeterBinder {

    private final CachedStats<DeliveryStats> stats;
    private final Clock clock;

    WebhookQueueMetrics(WebhookDeliveryRepository deliveries, Clock clock) {
        this.stats = new CachedStats<>("webhook queue statistics", deliveries::stats, clock, Duration.ofSeconds(5));
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("paymesh.webhooks.pending", this, m -> m.read(DeliveryStats::pending))
                .description("Webhook deliveries waiting to be sent or retried")
                .register(registry);
        Gauge.builder("paymesh.webhooks.dead", this, m -> m.read(DeliveryStats::dead))
                .description("Webhook deliveries that gave up; the merchant can replay them")
                .register(registry);
        Gauge.builder("paymesh.webhooks.oldest.due.lag", this, m -> m.read(this::lagSeconds))
                .description("How long the most overdue webhook delivery has been due; above zero means the worker is behind")
                .baseUnit("seconds")
                .register(registry);
    }

    private double lagSeconds(DeliveryStats current) {
        Instant now = clock.instant();
        return current.earliestDue() == null || !current.earliestDue().isBefore(now)
                ? 0
                : Duration.between(current.earliestDue(), now).toSeconds();
    }

    private double read(ToDoubleFunction<DeliveryStats> extractor) {
        DeliveryStats current = stats.get();
        return current == null ? Double.NaN : extractor.applyAsDouble(current);
    }
}