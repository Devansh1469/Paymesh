package com.paymesh.payment.domain;

/** A payment rule was violated. Mapped to HTTP 422 at the API edge. */
public class PaymentValidationException extends RuntimeException {

    public PaymentValidationException(String message) {
        super(message);
    }
}