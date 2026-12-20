package com.paymesh.ledger.adapter.out.jdbc;

import com.paymesh.common.money.Money;
import com.paymesh.ledger.domain.Direction;
import com.paymesh.ledger.domain.JournalEntry;
import com.paymesh.ledger.domain.JournalRepository;
import com.paymesh.ledger.domain.Posting;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcJournalRepository implements JournalRepository {

    private static final String INSERT_ENTRY = """
            INSERT INTO journal_entries (id, reference, description, created_at)
            VALUES (:id, :reference, :description, :createdAt)
            ON CONFLICT (reference) DO NOTHING
            """;

    private static final String INSERT_POSTING = """
            INSERT INTO postings (journal_entry_id, account_id, direction, amount_paise)
            VALUES (?, ?, ?, ?)
            """;

    // Both sums come from one statement, hence one snapshot: debits and credits cannot be torn
    // by a commit that lands between two separate queries.
    private static final String TOTALS = """
            SELECT COALESCE(SUM(p.amount_paise) FILTER (WHERE p.direction = 'DEBIT'), 0)  AS debits,
                   COALESCE(SUM(p.amount_paise) FILTER (WHERE p.direction = 'CREDIT'), 0) AS credits
              FROM postings p
              JOIN journal_entries e ON e.id = p.journal_entry_id
             WHERE p.account_id = :accountId
               AND e.created_at <= :asOf
            """;

    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    JdbcJournalRepository(JdbcClient jdbc, JdbcTemplate template) {
        this.jdbc = jdbc;
        this.template = template;
    }

    @Override
    public boolean append(JournalEntry entry) {
        int inserted = jdbc.sql(INSERT_ENTRY)
                .param("id", entry.id())
                .param("reference", entry.reference())
                .param("description", entry.description())
                .param("createdAt", Timestamps.toDb(entry.createdAt()))
                .update();
        if (inserted == 0) {
            return false;
        }
        template.batchUpdate(INSERT_POSTING, entry.postings(), entry.postings().size(), (ps, posting) -> {  //ps ParameterizedPreparedStatementSetter
            ps.setObject(1, entry.id());
            ps.setObject(2, posting.accountId());
            ps.setString(3, posting.direction().name());
            ps.setLong(4, posting.amount().paise());
        });
        return true;
    }

    @Override
    public Optional<JournalEntry> findByReference(String reference) {
        return jdbc.sql("SELECT id, reference, description, created_at FROM journal_entries WHERE reference = :reference")
                .param("reference", reference)
                .query((rs, rowNum) -> new EntryRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("reference"),
                        rs.getString("description"),
                        Timestamps.fromDb(rs, "created_at")))
                .optional()
                .map(row -> new JournalEntry(
                        row.id(), row.reference(), row.description(), row.createdAt(), postingsOf(row.id())));
    }

    @Override
    public Totals totals(UUID accountId, Instant asOf) {
        return jdbc.sql(TOTALS)
                .param("accountId", accountId)
                .param("asOf", Timestamps.toDb(asOf))
                .query((rs, rowNum) -> new Totals(
                        Money.ofPaise(rs.getLong("debits")), Money.ofPaise(rs.getLong("credits"))))
                .single(); //expect exactly one row in the result.
    }

    private List<Posting> postingsOf(UUID entryId) {
        return jdbc.sql("""
                        SELECT account_id, direction, amount_paise
                          FROM postings WHERE journal_entry_id = :id ORDER BY id
                        """)
                .param("id", entryId)
                .query((rs, rowNum) -> new Posting(
                        rs.getObject("account_id", UUID.class),
                        Direction.valueOf(rs.getString("direction")),
                        Money.ofPaise(rs.getLong("amount_paise"))))
                .list();
    }

    private record EntryRow(UUID id, String reference, String description, Instant createdAt) {}
}