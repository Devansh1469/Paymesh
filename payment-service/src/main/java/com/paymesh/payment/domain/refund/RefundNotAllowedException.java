package com.paymesh.payment.domain.refund;

/** The refund breaks a business rule (not a succeeded payment, or more than is left). Mapped to HTTP 422. */
public class RefundNotAllowedException extends RuntimeException {

    public RefundNotAllowedException(String message) {
        super(message);
    }
}