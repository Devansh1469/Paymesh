package com.paymesh.payment.domain.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WebhookEventTypeTest {

    @Test
    void everyTypeRoundTripsThroughItsWireName() {
        for (WebhookEventType type : WebhookEventType.values()) {
            assertThat(WebhookEventType.fromWireName(type.wireName())).contains(type);
        }
    }

    @Test
    void anUnknownNameIsNotAType() {
        assertThat(WebhookEventType.fromWireName("payment.exploded")).isEmpty();
        assertThat(WebhookEventType.fromWireName("PAYMENT_SUCCEEDED")).isEmpty();
    }

    @Test
    void theWireNamesAreAPublishedContract() {
        assertThat(WebhookEventType.wireNames())
                .containsExactly("payment.succeeded", "payment.failed", "refund.succeeded", "refund.failed");
    }
}