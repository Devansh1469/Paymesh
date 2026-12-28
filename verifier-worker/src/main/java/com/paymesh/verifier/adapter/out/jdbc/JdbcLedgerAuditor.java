package com.paymesh.verifier.adapter.out.jdbc;

import com.paymesh.verifier.domain.LedgerAuditor;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain read-only SQL against the ledger's tables. Each public method is one consistent snapshot. */
@Repository
class JdbcLedgerAuditor implements LedgerAuditor {

    // direction is a plain text column, so a corrupt value counts as zero here and is caught by invalidPostings.
    private static final String IMBALANCE =
            "SUM(CASE direction WHEN 'DEBIT' THEN amount_paise WHEN 'CREDIT' THEN -amount_paise ELSE 0 END)";

    private static final String UNBALANCED = """
            SELECT journal_entry_id::text || ' (off by ' || %s::text || ' paise)' AS example
              FROM postings
             GROUP BY journal_entry_id
            HAVING %s <> 0
            """.formatted(IMBALANCE, IMBALANCE);

    private static final String TOO_FEW_POSTINGS = """
            SELECT e.id::text || ' (' || count(p.id)::text || ' postings)' AS example
              FROM journal_entries e
              LEFT JOIN postings p ON p.journal_entry_id = e.id
             GROUP BY e.id
            HAVING count(p.id) < 2
            """;

    private static final String ORPHANS = """
            SELECT 'posting ' || p.id::text || ' -> missing '
                   || CASE WHEN e.id IS NULL THEN 'entry ' || p.journal_entry_id::text
                           ELSE 'account ' || p.account_id::text END AS example
              FROM postings p
              LEFT JOIN journal_entries e ON e.id = p.journal_entry_id
              LEFT JOIN accounts a ON a.id = p.account_id
             WHERE e.id IS NULL OR a.id IS NULL
            """;

    private static final String INVALID = """
            SELECT 'posting ' || id::text || ' (' || direction || ' ' || amount_paise::text || ' paise)' AS example
              FROM postings
             WHERE amount_paise <= 0 OR direction NOT IN ('DEBIT', 'CREDIT')
            """;

    /**
     * One short fingerprint per entry, summed. The sum does not depend on row order, and it changes if any
     * entry is edited, removed or inserted at or below the sequence number. The timestamp is hashed as epoch
     * seconds, not text, so the digest does not depend on the session's time zone.
     */
    private static final String DIGEST = """
            SELECT count(*) AS entries,
                   COALESCE(SUM(('x' || substr(md5(entry_text), 1, 15))::bit(60)::bigint), 0) AS digest
              FROM (
                    SELECT e.id::text || '|' || e.reference || '|' || extract(epoch FROM e.created_at)::text || '|'
                           || COALESCE((SELECT string_agg(p.account_id::text || ':' || p.direction || ':' || p.amount_paise::text,
                                                          ',' ORDER BY p.id)
                                          FROM postings p
                                         WHERE p.journal_entry_id = e.id), '') AS entry_text
                      FROM journal_entries e
                     WHERE e.seq <= :upToSeq
                   ) t
            """;

    private final JdbcClient jdbc;

    JdbcLedgerAuditor(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Totals totals() {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(amount_paise) FILTER (WHERE direction = 'DEBIT'), 0) AS debits,
                               COALESCE(SUM(amount_paise) FILTER (WHERE direction = 'CREDIT'), 0) AS credits
                          FROM postings
                        """)
                .query((rs, rowNum) -> new Totals(rs.getBigDecimal("debits"), rs.getBigDecimal("credits")))
                .single();
    }

    @Override
    public Violations unbalancedEntries(int sampleSize) {
        return violations(UNBALANCED, sampleSize);
    }

    @Override
    public Violations entriesWithTooFewPostings(int sampleSize) {
        return violations(TOO_FEW_POSTINGS, sampleSize);
    }

    @Override
    public Violations orphanPostings(int sampleSize) {
        return violations(ORPHANS, sampleSize);
    }

    @Override
    public Violations invalidPostings(int sampleSize) {
        return violations(INVALID, sampleSize);
    }

    @Override
    public long settledUpTo(Instant cutoff) {
        return jdbc.sql("SELECT COALESCE(max(seq), 0) FROM journal_entries WHERE created_at <= :cutoff")
                .param("cutoff", OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC))
                .query(Long.class)
                .single();
    }

    @Override
    public HistoryDigest digestUpTo(long upToSeq) {
        return jdbc.sql(DIGEST)
                .param("upToSeq", upToSeq)
                .query((rs, rowNum) -> new HistoryDigest(rs.getLong("entries"), rs.getBigDecimal("digest").toPlainString()))
                .single();
    }

    /** The count is exact; only a small sample of what was found is fetched. */
    private Violations violations(String examplesQuery, int sampleSize) {
        long count = jdbc.sql("SELECT count(*) FROM (" + examplesQuery + ") v").query(Long.class).single();
        if (count == 0) {
            return Violations.NONE;
        }
        List<String> examples = jdbc.sql("SELECT example FROM (" + examplesQuery + ") v LIMIT :limit")
                .param("limit", sampleSize)
                .query(String.class)
                .list();
        return new Violations(count, examples);
    }
}