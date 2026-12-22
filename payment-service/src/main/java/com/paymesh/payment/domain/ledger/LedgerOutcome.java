package com.paymesh.payment.domain.ledger;

/** What the ledger answered. Mirrors ChargeOutcome: only an outage is worth retrying. */
public sealed interface LedgerOutcome {

    /** Posted, or already posted: the ledger deduplicates by reference, so both are success. */
    record Recorded() implements LedgerOutcome {}

    /** The ledger refused the entry for good. Retrying cannot help, so a human has to look. */
    record Rejected(String reason) implements LedgerOutcome {}

    /** No usable answer (outage, timeout, overload). Safe to retry. */
    record Unavailable(String reason) implements LedgerOutcome {}
}