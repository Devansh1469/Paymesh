package com.paymesh.payment.domain.webhook;

/** A webhook endpoint or request breaks a rule. Mapped to HTTP 422. */
public class WebhookValidationException extends RuntimeException {

    public WebhookValidationException(String message) {
        super(message);
    }
}