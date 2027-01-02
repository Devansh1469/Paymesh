package com.paymesh.ledger.adapter.out.jdbc;

import com.paymesh.ledger.domain.EntrySummary;
import com.paymesh.ledger.domain.EntrySummaryRepository;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcEntrySummaryRepository implements EntrySummaryRepository {

    // If your schema names these differently, change them here and nowhere else.
    private static final String ENTRIES = "journal_entries";
    private static final String POSTINGS = "postings";
    private static final String POSTING_ENTRY = "journal_entry_id";
    private static final String POSTING_AMOUNT = "amount_paise";

    private final JdbcClient jdbc;

    JdbcEntrySummaryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Half the sum of all postings: debits equal credits in every entry, so this is the entry's total. */
    @Override
    public List<EntrySummary> findByReferences(Collection<String> references) {
        if (references.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT e.reference AS reference, SUM(ABS(p.%s)) / 2 AS total
                          FROM %s e JOIN %s p ON p.%s = e.id
                         WHERE e.reference IN (:references)
                         GROUP BY e.reference
                        """.formatted(POSTING_AMOUNT, ENTRIES, POSTINGS, POSTING_ENTRY))
                .param("references", references)
                .query((rs, rowNum) -> new EntrySummary(rs.getString("reference"), rs.getLong("total")))
                .list();
    }
}