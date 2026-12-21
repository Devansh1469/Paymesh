package com.paymesh.psp.simulator;

public record ChargeResponse(Status status, String pspReference, String declineReason) {

    public enum Status {
        APPROVED,
        DECLINED
    }

    static ChargeResponse approved(String pspReference) {
        return new ChargeResponse(Status.APPROVED, pspReference, null);
    }

    static ChargeResponse declined(String pspReference, String reason) {
        return new ChargeResponse(Status.DECLINED, pspReference, reason);
    }
}