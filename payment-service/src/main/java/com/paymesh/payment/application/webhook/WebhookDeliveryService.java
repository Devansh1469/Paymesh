package com.paymesh.payment.application.webhook;

import com.paymesh.payment.domain.webhook.DeliveryStatus;
import com.paymesh.payment.domain.webhook.DeliverySummary;
import com.paymesh.payment.domain.webhook.WebhookDeliveryRepository;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class WebhookDeliveryService {

    private static final int MAX_LIMIT = 200;

    private final WebhookDeliveryRepository deliveries;

    public WebhookDeliveryService(WebhookDeliveryRepository deliveries) {
        this.deliveries = deliveries;
    }

    /** Newest first. @param status null for every status */
    public List<DeliverySummary> list(String merchantId, DeliveryStatus status, int limit) {
        return deliveries.list(merchantId, status, Math.max(1, Math.min(limit, MAX_LIMIT)));
    }
}