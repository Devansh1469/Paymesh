package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.PostgresTestSupport;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

class SettlementSchemaTest extends PostgresTestSupport {

    @Autowired
    private JdbcClient jdbc;

    private UUID file(OffsetDateTime from, OffsetDateTime to, String checksum, int lines) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO settlement_files (id, provider, window_from, window_to, generated_at, checksum, line_count,
                                                      charge_total_paise, refund_total_paise, imported_at)
                        VALUES (:id, 'alpha', :from, :to, :at, :checksum, :lines, 0, 0, :at)
                        """)
                .param("id", id).param("from", from).param("to", to).param("at", OffsetDateTime.now())
                .param("checksum", checksum).param("lines", lines).update();
        return id;
    }

    private UUID file() {
        OffsetDateTime now = OffsetDateTime.now();
        return file(now.minusDays(1), now, UUID.randomUUID().toString().replace("-", "") + "0".repeat(32), 0);
    }

    private void line(UUID fileId, String type, String reference, long amount) {
        jdbc.sql("""
                        INSERT INTO settlement_lines (file_id, record_type, merchant_reference, psp_reference, amount_paise, occurred_at)
                        VALUES (:file, :type, :reference, 'sim_x', :amount, :at)
                        """)
                .param("file", fileId).param("type", type).param("reference", reference).param("amount", amount)
                .param("at", OffsetDateTime.now()).update();
    }

    @Test
    void aWindowMustEndAfterItStarts() {
        OffsetDateTime now = OffsetDateTime.now();

        assertThatThrownBy(() -> file(now, now, UUID.randomUUID().toString().replace("-", "") + "0".repeat(32), 0))
                .hasStackTraceContaining("settlement_files_window_valid");
    }

    @Test
    void aLineMustBeAKnownTypeWithAPositiveAmount() {
        UUID file = file();

        assertThatThrownBy(() -> line(file, "INVALID", "a:1", 100)).hasStackTraceContaining("settlement_lines_type_valid");
        assertThatThrownBy(() -> line(file, "CHARGE", "a:2", 0)).hasStackTraceContaining("settlement_lines_amount_positive");
        assertThatThrownBy(() -> line(file, "CHARGE", "a:3", -5)).hasStackTraceContaining("settlement_lines_amount_positive");
    }

    @Test
    void aFileCannotListTheSameChargeTwiceButAChargeAndARefundMayShareAReference() {
        UUID file = file();
        line(file, "CHARGE", "same", 100);
        line(file, "REFUND", "same", 40);

        assertThatThrownBy(() -> line(file, "CHARGE", "same", 100)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aLineMustBelongToAFile() {
        assertThatThrownBy(() -> line(UUID.randomUUID(), "CHARGE", "a:1", 100)).hasStackTraceContaining("settlement_lines_file_id_fkey");
    }

    @Test
    void storedFilesAreEvidenceAndCannotBeEditedDeletedOrTruncated() {
        UUID file = file();
        line(file, "CHARGE", "a:1", 100);

        assertThatThrownBy(() -> jdbc.sql("UPDATE settlement_files SET line_count = 99 WHERE id = :id").param("id", file).update())
                .hasStackTraceContaining("never edited");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM settlement_files WHERE id = :id").param("id", file).update())
                .hasStackTraceContaining("never edited");
        assertThatThrownBy(() -> jdbc.sql("UPDATE settlement_lines SET amount_paise = 1 WHERE file_id = :id").param("id", file).update())
                .hasStackTraceContaining("never edited");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM settlement_lines WHERE file_id = :id").param("id", file).update())
                .hasStackTraceContaining("never edited");
        assertThatThrownBy(() -> jdbc.sql("TRUNCATE settlement_lines").update()).hasStackTraceContaining("never edited");
        assertThatThrownBy(() -> jdbc.sql("TRUNCATE settlement_files CASCADE").update()).hasStackTraceContaining("never edited");
    }
}