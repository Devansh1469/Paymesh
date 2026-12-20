package com.paymesh.ledger.domain;

import com.paymesh.common.money.Money;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Port: append-only storage of journal entries. There is deliberately no update or delete. */
public interface JournalRepository {

    /**
     * Appends the entry and all its postings atomically.
     *
     * @return false, writing nothing, if the reference has already been used
     */
    boolean append(JournalEntry entry);

    Optional<JournalEntry> findByReference(String reference);

    /** Debit and credit sums for an account over entries created at or before {@code asOf}. */
    Totals totals(UUID accountId, Instant asOf);

    record Totals(Money debits, Money credits) {}
}