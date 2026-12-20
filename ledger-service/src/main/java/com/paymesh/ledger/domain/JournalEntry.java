package com.paymesh.ledger.domain;

import com.paymesh.common.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Aggregate root: one atomic movement of money, made of two or more postings.
 *
 * <p>The balance invariant lives in the canonical constructor, so an unbalanced
 * entry cannot exist as an object. Rows loaded from the database go through the
 * same constructor, which also catches corrupted data. The database enforces the
 * same rule at commit time (see V1 migration).
 */
public record JournalEntry(
        UUID id, String reference, String description, Instant createdAt, List<Posting> postings) {

    private static final int MAX_REFERENCE_LENGTH = 128;
    private static final int MAX_DESCRIPTION_LENGTH = 255;

    public JournalEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(createdAt, "createdAt");
        requireText(reference, "reference", MAX_REFERENCE_LENGTH);
        requireText(description, "description", MAX_DESCRIPTION_LENGTH);
        Objects.requireNonNull(postings, "postings");

        postings = List.copyOf(postings); // defensive copy keeps the entry immutable
        if (postings.size() < 2) {
            throw new LedgerValidationException("an entry needs at least two postings");
        }
        Money debits = total(postings, Direction.DEBIT);
        Money credits = total(postings, Direction.CREDIT);
        if (!debits.equals(credits)) {
            throw new LedgerValidationException(
                    "entry is unbalanced: debits=%s credits=%s".formatted(debits, credits));
        }
    }

    public static JournalEntry create(
            String reference, String description, List<Posting> postings, Clock clock) {
        return new JournalEntry(UUID.randomUUID(), reference, description, clock.instant(), postings);
    }

    /**
     * Used to tell a harmless replay of a reference from a conflicting reuse of it.
     * Order is irrelevant; duplicates are not.
     */
    public boolean hasSamePostingsAs(JournalEntry other) {
        return tally(postings).equals(tally(other.postings));
    }

    private static Map<Posting, Long> tally(List<Posting> postings) {
        return postings.stream()
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
    }

    private static Money total(List<Posting> postings, Direction side) {
        try {
            return postings.stream()
                    .filter(p -> p.direction() == side)
                    .map(Posting::amount)
                    .reduce(Money.ZERO, Money::plus);
        } catch (ArithmeticException e) {
            throw new LedgerValidationException("posting amounts overflow");
        }
    }

    private static void requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new LedgerValidationException(field + " must be 1-" + maxLength + " characters");
        }
    }
}