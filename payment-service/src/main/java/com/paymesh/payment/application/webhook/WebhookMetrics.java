package com.paymesh.payment.application.webhook;

/** What the delivery worker reports about itself. Implemented with Micrometer, kept out of the worker. */
public interface WebhookMetrics {

    void delivered();

    /** An attempt failed and another is scheduled. */
    void retrying();

    void deadLettered();
}