package com.paymesh.payment.domain.webhook;

import java.util.List;

public interface WebhookDeliveryRepository {

    /** Newest first. @param status null for every status */
    List<DeliverySummary> list(String merchantId, DeliveryStatus status, int limit);
}