package com.paymesh.payment.domain;

public class IllegalPaymentTransitionException extends RuntimeException {

    public IllegalPaymentTransitionException(PaymentStatus from, PaymentStatus to) {
        super("payment cannot move from %s to %s".formatted(from, to));
    }
}