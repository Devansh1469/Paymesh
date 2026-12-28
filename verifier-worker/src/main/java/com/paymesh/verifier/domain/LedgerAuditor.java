package com.paymesh.verifier.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Port for read-only questions about the ledger's data. Every method is one query that sees one
 * consistent snapshot, and every invariant asked about holds at each commit point.
 */
public interface LedgerAuditor {

    record Totals(BigDecimal debits, BigDecimal credits) {}

    record Violations(long count, List<String> examples) {
        public static final Violations NONE = new Violations(0, List.of());
    }

    record HistoryDigest(long entries, String digest) {}

    Totals totals();

    Violations unbalancedEntries(int sampleSize);

    Violations entriesWithTooFewPostings(int sampleSize);

    Violations orphanPostings(int sampleSize);

    Violations invalidPostings(int sampleSize);

    /** The highest sequence number among entries created at or before the cutoff; 0 if there are none. */
    long settledUpTo(Instant cutoff);

    /** Count and digest of every entry whose sequence number is at most {@code upToSeq}. */
    HistoryDigest digestUpTo(long upToSeq);
}