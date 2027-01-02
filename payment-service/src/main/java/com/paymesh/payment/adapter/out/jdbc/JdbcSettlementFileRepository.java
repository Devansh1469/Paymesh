package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.reconciliation.ParsedSettlement;
import com.paymesh.payment.domain.reconciliation.SettlementFile;
import com.paymesh.payment.domain.reconciliation.SettlementFileRepository;
import com.paymesh.payment.domain.reconciliation.SettlementLine;
import com.paymesh.payment.domain.reconciliation.SettlementRecordType;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcSettlementFileRepository implements SettlementFileRepository {

    private static final String FILE_COLUMNS = """
            id, provider, window_from, window_to, generated_at, checksum, line_count, charge_total_paise,
            refund_total_paise, imported_at
            """;

    private static final String INSERT_LINE = """
            INSERT INTO settlement_lines (file_id, record_type, merchant_reference, psp_reference, amount_paise, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    JdbcSettlementFileRepository(JdbcClient jdbc, JdbcTemplate template) {
        this.jdbc = jdbc;
        this.template = template;
    }

    /**
     * A single statement decides a race between two imports of the same file: the loser waits for the winner's
     * commit, then finds the row and reports that it already existed.
     */
    @Override
    public StoredFile store(ParsedSettlement parsed, String checksum, UUID id, Instant now) {
        int inserted = jdbc.sql("""
                        INSERT INTO settlement_files (id, provider, window_from, window_to, generated_at, checksum,
                                                      line_count, charge_total_paise, refund_total_paise, imported_at)
                        VALUES (:id, :provider, :from, :to, :generatedAt, :checksum, :lineCount, :charges, :refunds, :now)
                        ON CONFLICT (provider, checksum) DO NOTHING
                        """)
                .param("id", id)
                .param("provider", parsed.provider())
                .param("from", Timestamps.toDb(parsed.windowFrom()))
                .param("to", Timestamps.toDb(parsed.windowTo()))
                .param("generatedAt", Timestamps.toDb(parsed.generatedAt()))
                .param("checksum", checksum)
                .param("lineCount", parsed.lines().size())
                .param("charges", parsed.chargeTotal().paise())
                .param("refunds", parsed.refundTotal().paise())
                .param("now", Timestamps.toDb(now))
                .update();
        if (inserted == 0) {
            SettlementFile existing = jdbc.sql("SELECT " + FILE_COLUMNS + " FROM settlement_files WHERE provider = :provider AND checksum = :checksum")
                    .param("provider", parsed.provider())
                    .param("checksum", checksum)
                    .query(JdbcSettlementFileRepository::map)
                    .single();
            return new StoredFile(existing, false);
        }
        insertLines(id, parsed.lines());
        return new StoredFile(
                new SettlementFile(id, parsed.provider(), parsed.windowFrom(), parsed.windowTo(), parsed.generatedAt(), checksum,
                        parsed.lines().size(), parsed.chargeTotal(), parsed.refundTotal(), now),
                true);
    }

    private void insertLines(UUID fileId, List<SettlementLine> lines) {
        template.batchUpdate(INSERT_LINE, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                SettlementLine line = lines.get(i);
                ps.setObject(1, fileId);
                ps.setString(2, line.recordType().name());
                ps.setString(3, line.merchantReference());
                ps.setString(4, line.pspReference());
                ps.setLong(5, line.amount().paise());
                ps.setObject(6, Timestamps.toDb(line.occurredAt()));
            }

            @Override
            public int getBatchSize() {
                return lines.size();
            }
        });
    }

    @Override
    public Optional<SettlementFile> findById(UUID id) {
        return jdbc.sql("SELECT " + FILE_COLUMNS + " FROM settlement_files WHERE id = :id")
                .param("id", id)
                .query(JdbcSettlementFileRepository::map)
                .optional();
    }

    @Override
    public List<SettlementFile> list(String provider, int limit) {
        return jdbc.sql("""
                        SELECT %s FROM settlement_files
                         WHERE (CAST(:provider AS VARCHAR) IS NULL OR provider = CAST(:provider AS VARCHAR))
                         ORDER BY imported_at DESC, id
                         LIMIT :limit
                        """.formatted(FILE_COLUMNS))
                .param("provider", provider)
                .param("limit", limit)
                .query(JdbcSettlementFileRepository::map)
                .list();
    }

    @Override
    public List<SettlementLine> lines(UUID fileId) {
        return jdbc.sql("""
                        SELECT record_type, merchant_reference, psp_reference, amount_paise, occurred_at
                          FROM settlement_lines WHERE file_id = :id ORDER BY occurred_at, id
                        """)
                .param("id", fileId)
                .query((rs, rowNum) -> new SettlementLine(
                        SettlementRecordType.valueOf(rs.getString("record_type")),
                        rs.getString("merchant_reference"),
                        rs.getString("psp_reference"),
                        Money.ofPaise(rs.getLong("amount_paise")),
                        Timestamps.fromDb(rs, "occurred_at")))
                .list();
    }

    private static SettlementFile map(ResultSet rs, int rowNum) throws SQLException {
        return new SettlementFile(
                rs.getObject("id", UUID.class),
                rs.getString("provider"),
                Timestamps.fromDb(rs, "window_from"),
                Timestamps.fromDb(rs, "window_to"),
                Timestamps.fromDb(rs, "generated_at"),
                rs.getString("checksum"),
                rs.getInt("line_count"),
                Money.ofPaise(rs.getLong("charge_total_paise")),
                Money.ofPaise(rs.getLong("refund_total_paise")),
                Timestamps.fromDb(rs, "imported_at"));
    }
}