package com.paymesh.payment.domain.webhook;

/** What came of one attempt. The reason is stored and shown to the merchant, so it must never carry internal detail. */
public sealed interface SendOutcome {

    record Delivered(int statusCode) implements SendOutcome {}

    /** @param statusCode the HTTP status the merchant answered, or null if there was no answer at all */
    record Failed(Integer statusCode, String reason) implements SendOutcome {}
}