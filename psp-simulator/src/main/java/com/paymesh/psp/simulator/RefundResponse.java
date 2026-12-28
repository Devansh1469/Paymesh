package com.paymesh.psp.simulator;

public record RefundResponse(Status status, String pspReference, String rejectReason) {

    public enum Status {
        REFUNDED,
        REJECTED
    }

    static RefundResponse refunded(String pspReference) {
        return new RefundResponse(Status.REFUNDED, pspReference, null);
    }

    static RefundResponse rejected(String pspReference, String reason) {
        return new RefundResponse(Status.REJECTED, pspReference, reason);
    }
}