package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.PostgresTestSupport;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class ReconciliationSchemaTest extends PostgresTestSupport {

    @Autowired
    private JdbcClient jdbc;

    private UUID file() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO settlement_files (id, provider, window_from, window_to, generated_at, checksum, line_count,
                                                      charge_total_paise, refund_total_paise, imported_at)
                        VALUES (:id, 'alpha', :from, :to, :at, :checksum, 0, 0, 0, :at)
                        """)
                .param("id", id).param("from", OffsetDateTime.now().minusDays(1)).param("to", OffsetDateTime.now())
                .param("at", OffsetDateTime.now()).param("checksum", id.toString().replace("-", "") + "0".repeat(32)).update();
        return id;
    }

    private void insertBreak(UUID file, String status, String type, boolean resolved, boolean cleared) {
        jdbc.sql("""
                        INSERT INTO reconciliation_breaks (id, break_key, provider, subject, type, reference, detail, status, window_from,
                                                           window_to, file_id, first_seen_at, last_seen_at, cleared_at, resolved_at, resolved_by, resolution)
                        VALUES (:id, :key, 'alpha', 'CHARGE', :type, 'r', 'd', :status, :from, :to, :file, :at, :at, :cleared, :resolved, :by, :resolution)
                        """)
                .param("id", UUID.randomUUID()).param("key", "k-" + UUID.randomUUID()).param("type", type).param("status", status)
                .param("from", OffsetDateTime.now().minusDays(1)).param("to", OffsetDateTime.now()).param("file", file)
                .param("at", OffsetDateTime.now()).param("cleared", cleared ? OffsetDateTime.now() : null)
                .param("resolved", resolved ? OffsetDateTime.now() : null).param("by", resolved ? "alice" : null)
                .param("resolution", resolved ? "ACKNOWLEDGED" : null).update();
    }

    @Test
    void aBreakMustHaveAKnownTypeAndStatus() {
        UUID file = file();

        assertThatThrownBy(() -> insertBreak(file, "OPEN", "MYSTERY", false, false)).hasStackTraceContaining("breaks_type_valid");
        assertThatThrownBy(() -> insertBreak(file, "PENDING", "UNKNOWN", false, false)).hasStackTraceContaining("breaks_status_valid");
    }

    @Test
    void aBreakIsResolvedExactlyWhenItHasAResolutionAndClearedExactlyWhenItHasAClearTime() {
        UUID file = file();

        assertThatThrownBy(() -> insertBreak(file, "RESOLVED", "UNKNOWN", false, false)).hasStackTraceContaining("breaks_resolved_iff");
        assertThatThrownBy(() -> insertBreak(file, "OPEN", "UNKNOWN", true, false)).hasStackTraceContaining("breaks_resolved_iff");
        assertThatThrownBy(() -> insertBreak(file, "CLEARED", "UNKNOWN", false, false)).hasStackTraceContaining("breaks_cleared_iff");
        insertBreak(file, "RESOLVED", "UNKNOWN", true, false);
        insertBreak(file, "CLEARED", "UNKNOWN", false, true);
    }

    @Test
    void runsAndReversalsAreAnAuditTrailThatCannotBeEdited() {
        UUID file = file();
        UUID run = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO reconciliation_runs (id, file_id, provider, window_from, window_to, margin_seconds, ledger_checked,
                                                         lines_checked, found, opened, reopened, cleared, started_at, finished_at)
                        VALUES (:id, :file, 'alpha', :from, :to, 0, true, 0, 0, 0, 0, 0, :at, :at)
                        """)
                .param("id", run).param("file", file).param("from", OffsetDateTime.now().minusDays(1)).param("to", OffsetDateTime.now())
                .param("at", OffsetDateTime.now()).update();

        assertThatThrownBy(() -> jdbc.sql("UPDATE reconciliation_runs SET found = 9 WHERE id = :id").param("id", run).update())
                .hasStackTraceContaining("audit trail");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM reconciliation_runs WHERE id = :id").param("id", run).update())
                .hasStackTraceContaining("audit trail");
    }
}