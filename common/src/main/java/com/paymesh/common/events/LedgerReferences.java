package com.paymesh.common.events;

import java.util.UUID;

/** The references the ledger books entries under, shared so reconciliation and the ledger cannot drift apart. */
public final class LedgerReferences {

    private LedgerReferences() {}

    public static String capture(UUID paymentId) {
        return "payment:" + paymentId;
    }

    public static String refund(UUID refundId) {
        return "refund:" + refundId;
    }
}