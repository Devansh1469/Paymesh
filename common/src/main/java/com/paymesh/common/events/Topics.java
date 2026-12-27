package com.paymesh.common.events;

/** Topic names shared by producers and consumers. The version is part of the name. */
public final class Topics {

    /** Payments captured at a provider, keyed by payment id. Additive changes only; a breaking change means v2. */
    public static final String PAYMENT_CAPTURED = "payments.captured.v1";

    /** Captures the ledger could not process, kept for inspection and replay. */
    public static final String PAYMENT_CAPTURED_DLT = PAYMENT_CAPTURED + ".dlt";

    private Topics() {}
}