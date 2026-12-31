package com.paymesh.payment.application.webhook;

import com.paymesh.payment.domain.webhook.DeliveryStatus;
import com.paymesh.payment.domain.webhook.DeliverySummary;
import com.paymesh.payment.domain.webhook.WebhookDeliveryRepository;
import java.time.Clock;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.stereotype.Service;

@Service
public class WebhookDeliveryService {

    private static final int MAX_LIMIT = 200;

    private final WebhookDeliveryRepository deliveries;
    private final Clock clock;

    public WebhookDeliveryService(WebhookDeliveryRepository deliveries, Clock clock) {
        this.deliveries = deliveries;
        this.clock = clock;
    }

    /** Newest first. @param status null for every status */
    public List<DeliverySummary> list(String merchantId, DeliveryStatus status, int limit) {
        return deliveries.list(merchantId, status, Math.max(1, Math.min(limit, MAX_LIMIT)));
    }

    /**
     * Sends an event to an endpoint again, for a merchant that lost it. It becomes a new delivery with its own
     * retries and its own 24 hours. It is refused while the event is still waiting to go to that endpoint,
     * because there is nothing to replay yet.
     */
    public DeliverySummary replay(long deliveryId, String merchantId) {
        DeliverySummary original = deliveries.find(deliveryId, merchantId)
                .orElseThrow(() -> new DeliveryNotFoundException(deliveryId));
        if (original.status() == DeliveryStatus.PENDING) {
            throw new WebhookConflictException("delivery %d is still waiting to be sent; there is nothing to replay yet".formatted(deliveryId));
        }
        OptionalLong created = deliveries.insertReplay(original.eventId(), original.endpointId(), original.paymentId(), clock.instant());
        if (created.isEmpty()) {
            // The unique index decides this, so two simultaneous replays cannot both succeed.
            throw new WebhookConflictException("this event is already waiting to be sent to that endpoint");
        }
        return deliveries.find(created.getAsLong(), merchantId)
                .orElseThrow(() -> new IllegalStateException("a replayed delivery vanished"));
    }
}