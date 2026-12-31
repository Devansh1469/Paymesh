package com.paymesh.payment.domain.webhook;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookEndpointRepository {

    /** @return false, writing nothing, if the merchant already has an endpoint for this URL */
    boolean insert(WebhookEndpoint endpoint);

    Optional<WebhookEndpoint> findById(UUID id);

    /** Oldest first, including disabled ones. */
    List<WebhookEndpoint> findByMerchant(String merchantId);

    List<WebhookEndpoint> findEnabledByMerchant(String merchantId);

    long countByMerchant(String merchantId);

    /** Stores the secrets and the enabled flag. The URL and the event types do not change after creation. */
    void update(WebhookEndpoint endpoint);
}