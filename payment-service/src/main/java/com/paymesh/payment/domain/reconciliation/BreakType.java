package com.paymesh.payment.domain.reconciliation;

public enum BreakType {
    /** The provider moved money, and our record of it exists but is not a success. */
    UNCONFIRMED,
    /** The provider moved money that we have no record of at all. */
    UNKNOWN,
    /** We recorded a success that the provider does not list. */
    MISSING_AT_PROVIDER,
    /** Both agree it happened, for different amounts. */
    AMOUNT_MISMATCH,
    /** We recorded a success that the ledger has no entry for. */
    MISSING_IN_LEDGER,
    /** The ledger's entry has a different total from our record. */
    LEDGER_AMOUNT_MISMATCH;

    /** Ledger breaks can only be cleared by a run that actually looked at the ledger. */
    public boolean ledgerFamily() {
        return this == MISSING_IN_LEDGER || this == LEDGER_AMOUNT_MISMATCH;
    }
}