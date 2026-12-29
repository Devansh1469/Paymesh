package com.paymesh.payment.domain.refund;

/** Lifecycle: PENDING -> SUCCEEDED | FAILED. Both end states are terminal. */
public enum RefundStatus {
    PENDING,
    SUCCEEDED,
    FAILED;

    public boolean canTransitionTo(RefundStatus target) {
        return this == PENDING && (target == SUCCEEDED || target == FAILED);
    }

    public boolean isTerminal() {
        return this != PENDING;
    }
}