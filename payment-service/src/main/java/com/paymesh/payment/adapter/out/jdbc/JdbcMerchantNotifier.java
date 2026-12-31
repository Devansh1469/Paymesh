package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.application.MerchantNotifier;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.webhook.WebhookEndpoint;
import com.paymesh.payment.domain.webhook.WebhookEndpointRepository;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Records a webhook event and one delivery per subscribed endpoint, using the caller's transaction. With no
 * subscribed endpoint it writes nothing, so a merchant without webhooks costs nothing.
 *
 * <p>Before inserting it locks the payment's row. Deliveries to one endpoint are sent in id order, so the ids
 * of one payment's events must be handed out in the order those events commit. Holding the row lock from the
 * insert until the commit guarantees that: the next event of the same payment cannot take an id until this
 * transaction is over.
 */
@Component
class JdbcMerchantNotifier implements MerchantNotifier {

    private final JdbcClient jdbc;
    private final WebhookEndpointRepository endpoints;
    private final WebhookPayloads payloads = new WebhookPayloads();

    JdbcMerchantNotifier(JdbcClient jdbc, WebhookEndpointRepository endpoints) {
        this.jdbc = jdbc;
        this.endpoints = endpoints;
    }

    @Override
    public void paymentCompleted(Payment payment) {
        WebhookEventType type = switch (payment.status()) {
            case SUCCEEDED -> WebhookEventType.PAYMENT_SUCCEEDED;
            case FAILED -> WebhookEventType.PAYMENT_FAILED;
            default -> throw new IllegalArgumentException(
                    "a payment that is %s is not announced to merchants".formatted(payment.status()));
        };
        publish(type, payment.merchantId(), payment.id(), payment.id(), payment.updatedAt(),
                eventId -> payloads.payment(eventId, type, payment));
    }

    @Override
    public void refundCompleted(Refund refund) {
        WebhookEventType type = switch (refund.status()) {
            case SUCCEEDED -> WebhookEventType.REFUND_SUCCEEDED;
            case FAILED -> WebhookEventType.REFUND_FAILED;
            case PENDING -> throw new IllegalArgumentException("a pending refund is not announced to merchants");
        };
        publish(type, refund.merchantId(), refund.paymentId(), refund.id(), refund.updatedAt(),
                eventId -> payloads.refund(eventId, type, refund));
    }

    private void publish(
            WebhookEventType type,
            String merchantId,
            UUID paymentId,
            UUID subjectId,
            Instant occurredAt,
            Function<UUID, String> payload) {
        List<WebhookEndpoint> targets = endpoints.findEnabledByMerchant(merchantId).stream()
                .filter(endpoint -> endpoint.subscribesTo(type))
                .toList();
        if (targets.isEmpty()) {
            return;
        }

        jdbc.sql("SELECT id FROM payments WHERE id = :id FOR UPDATE")
                .param("id", paymentId)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("webhook event for unknown payment " + paymentId));

        // Derived from the event and its subject, so announcing the same outcome twice cannot make a second event.
        UUID eventId = UUID.nameUUIDFromBytes((type.wireName() + ":" + subjectId).getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                        INSERT INTO webhook_events (id, merchant_id, payment_id, type, payload, created_at)
                        VALUES (:id, :merchantId, :paymentId, :type, :payload, :createdAt)
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("id", eventId)
                .param("merchantId", merchantId)
                .param("paymentId", paymentId)
                .param("type", type.wireName())
                .param("payload", payload.apply(eventId))
                .param("createdAt", Timestamps.toDb(occurredAt))
                .update();

        for (WebhookEndpoint endpoint : targets) {
            jdbc.sql("""
                            INSERT INTO webhook_deliveries (event_id, endpoint_id, payment_id, next_attempt_at, created_at)
                            VALUES (:eventId, :endpointId, :paymentId, :now, :now)
                            ON CONFLICT DO NOTHING
                            """)
                    .param("eventId", eventId)
                    .param("endpointId", endpoint.id())
                    .param("paymentId", paymentId)
                    .param("now", Timestamps.toDb(occurredAt))
                    .update();
        }
    }
}