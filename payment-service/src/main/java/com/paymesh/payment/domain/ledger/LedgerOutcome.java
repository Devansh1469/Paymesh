package com.paymesh.payment.domain.ledger;

/** What the transport answered. Mirrors ChargeOutcome: only an outage is worth retrying. */
public sealed interface LedgerOutcome {

    /**
     * The capture was handed over and acknowledged: the broker has it (Kafka), or the ledger has
     * booked it (HTTP). Handing over the same capture twice is harmless, so both count.
     */
    record Delivered() implements LedgerOutcome {}

    /** The capture can never be delivered as it is (too large, or not serialisable). Retrying cannot help. */
    record Rejected(String reason) implements LedgerOutcome {}

    /** No usable answer (outage, timeout, overload). Safe to retry. */
    record Unavailable(String reason) implements LedgerOutcome {}
}