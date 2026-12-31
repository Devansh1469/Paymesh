package com.paymesh.payment.domain.webhook;

/** Port for the HTTP call to a merchant. Implementations return an outcome and never throw for an expected failure. */
public interface WebhookSender {

    SendOutcome send(WebhookRequest request);
}