package com.paymesh.payment.config;

import com.paymesh.payment.application.webhook.WebhookDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The only place that knows webhook delivery runs on a timer; the dispatcher itself is plain logic. */
@Component
class WebhookScheduler {

    private static final Logger log = LoggerFactory.getLogger(WebhookScheduler.class);

    private final WebhookDispatcher dispatcher;
    private final boolean enabled;

    WebhookScheduler(WebhookDispatcher dispatcher, WebhookProperties properties) {
        this.dispatcher = dispatcher;
        this.enabled = properties.delivery().enabled();
    }

    // fixedDelay, not fixedRate: a slow batch never overlaps itself.
    @Scheduled(fixedDelayString = "${paymesh.webhooks.delivery.poll-interval-millis}")
    void poll() {
        if (!enabled) {
            return;
        }
        try {
            dispatcher.runOnce();
        } catch (RuntimeException e) {
            // A failed poll (e.g. database down) must not kill the schedule.
            log.error("webhook delivery poll failed", e);
        }
    }
}