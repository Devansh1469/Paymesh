package com.paymesh.payment.domain.refund;

public class IllegalRefundTransitionException extends RuntimeException {

    public IllegalRefundTransitionException(RefundStatus from, RefundStatus to) {
        super("refund cannot move from %s to %s".formatted(from, to));
    }
}