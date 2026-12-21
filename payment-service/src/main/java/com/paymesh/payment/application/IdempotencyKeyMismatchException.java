package com.paymesh.payment.application;

/** The key was already used for a different request. Mapped to HTTP 422. */
public class IdempotencyKeyMismatchException extends RuntimeException {

    public IdempotencyKeyMismatchException() {
        super("Idempotency-Key was already used with a different request");
    }
}