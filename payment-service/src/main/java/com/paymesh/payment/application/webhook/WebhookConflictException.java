package com.paymesh.payment.application.webhook;

public class WebhookConflictException extends RuntimeException {

    public WebhookConflictException(String message) {
        super(message);
    }
}