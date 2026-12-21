package com.paymesh.payment.domain;

/**
 * Lifecycle: CREATED -> PROCESSING -> SUCCEEDED | FAILED. Both end states are terminal.
 * Refund states are added in a later phase.
 */
public enum PaymentStatus {
    CREATED,
    PROCESSING,
    SUCCEEDED,
    FAILED;

    public boolean canTransitionTo(PaymentStatus target) {
        return switch (this) {
            case CREATED -> target == PROCESSING;
            case PROCESSING -> target == SUCCEEDED || target == FAILED;
            case SUCCEEDED, FAILED -> false;
        };
    }

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED;
    }
}