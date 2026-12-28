package com.paymesh.verifier.domain;

public enum Check {
    GLOBAL_BALANCE("Total debits equal total credits across the whole ledger"),
    ENTRY_BALANCE("Every journal entry balances on its own"),
    ENTRY_POSTINGS("Every journal entry has at least two postings"),
    ORPHAN_POSTINGS("Every posting points at an existing entry and account"),
    POSTING_VALIDITY("Every posting has a positive amount and a valid direction"),
    HISTORY_INTACT("Entries covered by an earlier checkpoint have not been changed or removed");

    private final String description;

    Check(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}