package com.paymesh.psp.simulator;

import java.time.Instant;

/** Money the provider moved: what it would list in its settlement file. */
public record ProviderEvent(
        Type type, String merchantReference, String pspReference, long amountPaise, Instant occurredAt) {

    public enum Type {
        CHARGE,
        REFUND
    }
}