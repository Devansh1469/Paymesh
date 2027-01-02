package com.paymesh.payment.application.reconciliation;

/** The break cannot be resolved that way right now (it is not open, or the provider refused). Mapped to HTTP 409. */
public class BreakConflictException extends RuntimeException {

    public BreakConflictException(String message) {
        super(message);
    }
}