package com.paymesh.payment.application.reconciliation;

/** This action does not make sense for this break, or the request is malformed. Mapped to HTTP 422. */
public class ResolutionNotAllowedException extends RuntimeException {

    public ResolutionNotAllowedException(String message) {
        super(message);
    }
}