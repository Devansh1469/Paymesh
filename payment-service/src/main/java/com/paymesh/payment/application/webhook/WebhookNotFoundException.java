package com.paymesh.payment.application.webhook;

import java.util.UUID;

/** No such endpoint for this merchant. Another merchant's endpoint looks exactly like one that does not exist. */
public class WebhookNotFoundException extends RuntimeException {

    public WebhookNotFoundException(UUID id) {
        super("webhook endpoint " + id + " not found");
    }
}