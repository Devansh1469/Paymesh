package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.reconciliation.BreakRepository;
import com.paymesh.payment.domain.reconciliation.BreakStatus;
import com.paymesh.payment.domain.reconciliation.BreakSubject;
import com.paymesh.payment.domain.reconciliation.BreakType;
import com.paymesh.payment.domain.reconciliation.FoundBreak;
import com.paymesh.payment.domain.reconciliation.ReconciliationBreak;
import com.paymesh.payment.domain.reconciliation.ResolutionAction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcBreakRepository implements BreakRepository {

    private static final String COLUMNS = """
            id, break_key, provider, subject, type, reference, payment_id, psp_reference, our_state, expected_paise,
            actual_paise, detail, status, window_from, window_to, file_id, first_seen_at, last_seen_at, cleared_at,
            resolved_at, resolved_by, resolution, resolution_note, last_action, last_action_at
            """;

    private final JdbcClient jdbc;

    JdbcBreakRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ApplyResult apply(Scope scope, UUID fileId, Instant now, List<FoundBreak> found, boolean ledgerChecked) {
        // Two runs of one scope are applied one after the other; the lock is released when the transaction ends.
        jdbc.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:scope, 0))) AS locked")
                .param("scope", scope.provider() + "|" + scope.from() + "|" + scope.to())
                .query(Integer.class).single();

        int opened = 0;
        int reopened = 0;
        Set<String> foundKeys = new HashSet<>();
        for (FoundBreak finding : found) {
            foundKeys.add(finding.key());
            Optional<String> existing = jdbc.sql("SELECT status FROM reconciliation_breaks WHERE break_key = :key")
                    .param("key", finding.key()).query(String.class).optional();
            if (existing.filter("RESOLVED"::equals).isPresent()) {
                continue; // a person decided this; re-running never reopens it
            }
            upsert(finding, scope, fileId, now);
            if (existing.isEmpty()) {
                opened++;
            } else if (existing.get().equals("CLEARED")) {
                reopened++;
            }
        }
        return new ApplyResult(found.size(), opened, reopened, clearStale(scope, foundKeys, ledgerChecked, now));
    }

    private void upsert(FoundBreak b, Scope scope, UUID fileId, Instant now) {
        jdbc.sql("""
                        INSERT INTO reconciliation_breaks (id, break_key, provider, subject, type, reference, payment_id, psp_reference,
                                                           our_state, expected_paise, actual_paise, detail, status, window_from, window_to,
                                                           file_id, first_seen_at, last_seen_at)
                        VALUES (:id, :key, :provider, :subject, :type, :reference, :paymentId, :pspReference, :ourState, :expected,
                                :actual, :detail, 'OPEN', :from, :to, :fileId, :now, :now)
                        ON CONFLICT (break_key) DO UPDATE SET
                            status = CASE WHEN reconciliation_breaks.status = 'CLEARED' THEN 'OPEN' ELSE reconciliation_breaks.status END,
                            cleared_at = CASE WHEN reconciliation_breaks.status = 'CLEARED' THEN NULL ELSE reconciliation_breaks.cleared_at END,
                            payment_id = EXCLUDED.payment_id, psp_reference = EXCLUDED.psp_reference, our_state = EXCLUDED.our_state,
                            expected_paise = EXCLUDED.expected_paise, actual_paise = EXCLUDED.actual_paise, detail = EXCLUDED.detail,
                            window_from = EXCLUDED.window_from, window_to = EXCLUDED.window_to, file_id = EXCLUDED.file_id,
                            last_seen_at = EXCLUDED.last_seen_at
                        WHERE reconciliation_breaks.status <> 'RESOLVED'
                        """)
                .param("id", UUID.randomUUID())
                .param("key", b.key())
                .param("provider", b.provider())
                .param("subject", b.subject().name())
                .param("type", b.type().name())
                .param("reference", b.reference())
                .param("paymentId", b.paymentId())
                .param("pspReference", b.pspReference())
                .param("ourState", b.ourState())
                .param("expected", b.expectedPaise())
                .param("actual", b.actualPaise())
                .param("detail", b.detail())
                .param("from", Timestamps.toDb(scope.from()))
                .param("to", Timestamps.toDb(scope.to()))
                .param("fileId", fileId)
                .param("now", Timestamps.toDb(now))
                .update();
    }

    private int clearStale(Scope scope, Set<String> foundKeys, boolean ledgerChecked, Instant now) {
        record Open(UUID id, String key, BreakType type) {}
        List<UUID> stale = new ArrayList<>();
        jdbc.sql("""
                        SELECT id, break_key, type FROM reconciliation_breaks
                         WHERE status = 'OPEN' AND provider = :provider AND window_from = :from AND window_to = :to
                        """)
                .param("provider", scope.provider())
                .param("from", Timestamps.toDb(scope.from()))
                .param("to", Timestamps.toDb(scope.to()))
                .query((rs, n) -> new Open(rs.getObject("id", UUID.class), rs.getString("break_key"), BreakType.valueOf(rs.getString("type"))))
                .list()
                .forEach(open -> {
                    // A run that could not look at the ledger must not declare its breaks gone.
                    if (!foundKeys.contains(open.key()) && (ledgerChecked || !open.type().ledgerFamily())) {
                        stale.add(open.id());
                    }
                });
        if (stale.isEmpty()) {
            return 0;
        }
        return jdbc.sql("UPDATE reconciliation_breaks SET status = 'CLEARED', cleared_at = :now WHERE id IN (:ids) AND status = 'OPEN'")
                .param("now", Timestamps.toDb(now))
                .param("ids", stale)
                .update();
    }

    @Override
    public Optional<ReconciliationBreak> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM reconciliation_breaks WHERE id = :id")
                .param("id", id).query(JdbcBreakRepository::map).optional();
    }

    @Override
    public List<ReconciliationBreak> list(BreakStatus status, String provider, BreakType type, int limit) {
        return jdbc.sql("""
                        SELECT %s FROM reconciliation_breaks
                         WHERE (CAST(:status AS VARCHAR) IS NULL OR status = CAST(:status AS VARCHAR))
                           AND (CAST(:provider AS VARCHAR) IS NULL OR provider = CAST(:provider AS VARCHAR))
                           AND (CAST(:type AS VARCHAR) IS NULL OR type = CAST(:type AS VARCHAR))
                         ORDER BY first_seen_at DESC, id
                         LIMIT :limit
                        """.formatted(COLUMNS))
                .param("status", status == null ? null : status.name())
                .param("provider", provider)
                .param("type", type == null ? null : type.name())
                .param("limit", limit)
                .query(JdbcBreakRepository::map)
                .list();
    }

    @Override
    public boolean resolve(UUID id, String resolution, String resolvedBy, String note, Instant now) {
        return jdbc.sql("""
                        UPDATE reconciliation_breaks
                           SET status = 'RESOLVED', resolved_at = :now, resolved_by = :by, resolution = :resolution, resolution_note = :note
                         WHERE id = :id AND status = 'OPEN'
                        """)
                .param("now", Timestamps.toDb(now)).param("by", resolvedBy).param("resolution", resolution)
                .param("note", note).param("id", id)
                .update() == 1;
    }

    @Override
    public void recordAction(UUID id, ResolutionAction action, Instant now) {
        jdbc.sql("UPDATE reconciliation_breaks SET last_action = :action, last_action_at = :now WHERE id = :id")
                .param("action", action.name()).param("now", Timestamps.toDb(now)).param("id", id).update();
    }

    @Override
    public BreakStats stats() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM reconciliation_breaks WHERE status = 'OPEN') AS open,
                               (SELECT min(first_seen_at) FROM reconciliation_breaks WHERE status = 'OPEN') AS oldest,
                               (SELECT max(finished_at) FROM reconciliation_runs) AS last_run
                        """)
                .query((rs, n) -> new BreakStats(rs.getLong("open"), instantOrNull(rs, "oldest"), instantOrNull(rs, "last_run")))
                .single();
    }

    private static Instant instantOrNull(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static ReconciliationBreak map(ResultSet rs, int rowNum) throws SQLException {
        return new ReconciliationBreak(
                rs.getObject("id", UUID.class), rs.getString("break_key"), rs.getString("provider"),
                BreakSubject.valueOf(rs.getString("subject")), BreakType.valueOf(rs.getString("type")), rs.getString("reference"),
                rs.getObject("payment_id", UUID.class), rs.getString("psp_reference"), rs.getString("our_state"),
                rs.getObject("expected_paise", Long.class), rs.getObject("actual_paise", Long.class), rs.getString("detail"),
                BreakStatus.valueOf(rs.getString("status")), Timestamps.fromDb(rs, "window_from"), Timestamps.fromDb(rs, "window_to"),
                rs.getObject("file_id", UUID.class), Timestamps.fromDb(rs, "first_seen_at"), Timestamps.fromDb(rs, "last_seen_at"),
                instantOrNull(rs, "cleared_at"), instantOrNull(rs, "resolved_at"), rs.getString("resolved_by"),
                rs.getString("resolution"), rs.getString("resolution_note"), rs.getString("last_action"), instantOrNull(rs, "last_action_at"));
    }
}