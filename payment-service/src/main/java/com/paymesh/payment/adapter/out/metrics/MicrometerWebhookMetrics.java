package com.paymesh.payment.adapter.out.metrics;

import com.paymesh.payment.application.webhook.WebhookMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
class MicrometerWebhookMetrics implements WebhookMetrics {

    private final Counter delivered;
    private final Counter retrying;
    private final Counter dead;

    MicrometerWebhookMetrics(MeterRegistry registry) {
        this.delivered = outcome(registry, "delivered");
        this.retrying = outcome(registry, "retry");
        this.dead = outcome(registry, "dead");
    }

    private static Counter outcome(MeterRegistry registry, String outcome) {
        // Registered up front, so the series exists (at zero) before the first delivery. rate() and alerts need that.
        return Counter.builder("paymesh.webhooks.deliveries")
                .description("Webhook delivery attempts, by how they ended")
                .tag("outcome", outcome)
                .register(registry);
    }

    @Override
    public void delivered() {
        delivered.increment();
    }

    @Override
    public void retrying() {
        retrying.increment();
    }

    @Override
    public void deadLettered() {
        dead.increment();
    }
}