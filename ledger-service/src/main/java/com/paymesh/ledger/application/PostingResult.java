package com.paymesh.ledger.application;

import com.paymesh.ledger.domain.JournalEntry;

/** {@code created} is false when the reference had already been recorded and this was a replay. */
public record PostingResult(JournalEntry entry, boolean created) {}