package com.paymesh.payment.domain.reconciliation;

import java.time.Instant;
import java.util.UUID;

/** A refund we made at a provider to undo a charge we never recorded. */
public record ProviderReversal(
        String reference, UUID breakId, String provider, String pspChargeReference, String pspReference, long amountPaise, Instant createdAt) {

    public static String referenceFor(UUID breakId) {
        return "reversal:" + breakId;
    }
}