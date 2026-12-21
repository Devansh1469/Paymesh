package com.paymesh.payment.application;

/** The original request for this idempotency key is still running. Mapped to HTTP 409. */
public class RequestInProgressException extends RuntimeException {

    public RequestInProgressException() {
        super("a request with this Idempotency-Key is still being processed; retry shortly");
    }
}