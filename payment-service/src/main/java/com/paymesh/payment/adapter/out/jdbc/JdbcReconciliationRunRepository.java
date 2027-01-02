package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.reconciliation.ReconciliationRun;
import com.paymesh.payment.domain.reconciliation.ReconciliationRunRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcReconciliationRunRepository implements ReconciliationRunRepository {

    private static final String COLUMNS = """
            id, file_id, provider, window_from, window_to, margin_seconds, ledger_checked, lines_checked, found, opened,
            reopened, cleared, started_at, finished_at
            """;

    private final JdbcClient jdbc;

    JdbcReconciliationRunRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(ReconciliationRun r) {
        jdbc.sql("""
                        INSERT INTO reconciliation_runs (id, file_id, provider, window_from, window_to, margin_seconds, ledger_checked,
                                                         lines_checked, found, opened, reopened, cleared, started_at, finished_at)
                        VALUES (:id, :fileId, :provider, :from, :to, :margin, :ledgerChecked, :lines, :found, :opened, :reopened,
                                :cleared, :startedAt, :finishedAt)
                        """)
                .param("id", r.id()).param("fileId", r.fileId()).param("provider", r.provider())
                .param("from", Timestamps.toDb(r.windowFrom())).param("to", Timestamps.toDb(r.windowTo()))
                .param("margin", r.marginSeconds()).param("ledgerChecked", r.ledgerChecked()).param("lines", r.linesChecked())
                .param("found", r.found()).param("opened", r.opened()).param("reopened", r.reopened()).param("cleared", r.cleared())
                .param("startedAt", Timestamps.toDb(r.startedAt())).param("finishedAt", Timestamps.toDb(r.finishedAt()))
                .update();
    }

    @Override
    public Optional<ReconciliationRun> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM reconciliation_runs WHERE id = :id")
                .param("id", id).query(JdbcReconciliationRunRepository::map).optional();
    }

    @Override
    public List<ReconciliationRun> list(String provider, int limit) {
        return jdbc.sql("""
                        SELECT %s FROM reconciliation_runs
                         WHERE (CAST(:provider AS VARCHAR) IS NULL OR provider = CAST(:provider AS VARCHAR))
                         ORDER BY finished_at DESC, id LIMIT :limit
                        """.formatted(COLUMNS))
                .param("provider", provider).param("limit", limit)
                .query(JdbcReconciliationRunRepository::map).list();
    }

    private static ReconciliationRun map(ResultSet rs, int rowNum) throws SQLException {
        return new ReconciliationRun(
                rs.getObject("id", UUID.class), rs.getObject("file_id", UUID.class), rs.getString("provider"),
                Timestamps.fromDb(rs, "window_from"), Timestamps.fromDb(rs, "window_to"), rs.getInt("margin_seconds"),
                rs.getBoolean("ledger_checked"), rs.getInt("lines_checked"), rs.getInt("found"), rs.getInt("opened"),
                rs.getInt("reopened"), rs.getInt("cleared"), Timestamps.fromDb(rs, "started_at"), Timestamps.fromDb(rs, "finished_at"));
    }
}