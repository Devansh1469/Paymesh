package com.paymesh.payment.domain.webhook;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

public interface WebhookDeliveryRepository {

    /** Newest first. @param status null for every status */
    List<DeliverySummary> list(String merchantId, DeliveryStatus status, int limit);

    /** Only a delivery to one of this merchant's endpoints is visible; anyone else's looks like one that does not exist. */
    Optional<DeliverySummary> find(long id, String merchantId);

    /**
     * Claims up to {@code limit} deliveries by leasing them: they are not due again for {@code lease}. A delivery
     * is claimable only if its endpoint is enabled and no earlier delivery of the same payment to the same
     * endpoint is still pending, so a payment's events go out one at a time, in order. Safe to call from several
     * instances at once; no delivery is handed out twice.
     */
    List<ClaimedDelivery> claimDue(Instant now, Duration lease, int limit);

    void markDelivered(long id, Instant now, int statusCode);

    void reschedule(long id, Instant nextAttemptAt, Integer statusCode, String error);

    void markDead(long id, Integer statusCode, String error);

    /** Queues the event for the endpoint again. @return empty, writing nothing, if that event is already waiting there */
    OptionalLong insertReplay(UUID eventId, UUID endpointId, UUID paymentId, Instant now);

    DeliveryStats stats();
}