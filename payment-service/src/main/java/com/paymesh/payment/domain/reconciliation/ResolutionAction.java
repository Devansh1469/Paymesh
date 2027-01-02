package com.paymesh.payment.domain.reconciliation;

public enum ResolutionAction {
    /** Refund a stray charge at the provider. Only for an UNCONFIRMED charge. */
    REVERSE_CHARGE,
    /** Queue a capture or refund for the ledger again. Only for MISSING_IN_LEDGER. Leaves the break open. */
    REPUBLISH,
    /** A person has looked and accepts it. Any open break, with a note. */
    ACKNOWLEDGE
}