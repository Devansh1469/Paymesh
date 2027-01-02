package com.paymesh.payment.application.reconciliation;

import static com.paymesh.payment.SettlementFiles.FROM;
import static com.paymesh.payment.SettlementFiles.NOON;
import static com.paymesh.payment.SettlementFiles.TO;
import static com.paymesh.payment.SettlementFiles.charge;
import static com.paymesh.payment.SettlementFiles.file;
import static com.paymesh.payment.SettlementFiles.refund;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.Concurrently;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.reconciliation.SettlementFormatException;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Unique references per test make each file's bytes (and so its checksum) its own. The providers are the configured ones. */
class SettlementImportServiceTest extends PostgresTestSupport {

    @Autowired
    private SettlementImportService service;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private JdbcClient jdbc;

    private static String uniqueFile(String provider) {
        String id = UUID.randomUUID().toString();
        return file(provider, List.of(
                charge(id + ":1", "sim_" + id, 49_900, Instant.parse("2026-12-31T09:58:12.123Z")),
                refund("rf-" + id, "simref_" + id, 5_000, Instant.parse("2026-12-31T09:59:00Z"))));
    }

    private double count(String result) {
        return meters.counter("paymesh.settlement.files", "result", result).count();
    }

    private static String sha256(String content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void importsAValidFileAndKeepsItsLines() throws Exception {
        String content = uniqueFile("alpha");

        ImportResult result = service.importFile(content);

        assertThat(result.created()).isTrue();
        assertThat(result.file().provider()).isEqualTo("alpha");
        assertThat(result.file().lineCount()).isEqualTo(2);
        assertThat(result.file().chargeTotal()).isEqualTo(Money.ofPaise(49_900));
        assertThat(result.file().refundTotal()).isEqualTo(Money.ofPaise(5_000));
        assertThat(result.file().checksum()).isEqualTo(sha256(content));
        assertThat(service.get(result.file().id())).isEqualTo(result.file());
    }

    @Test
    void theSameFileAgainIsRecognisedAndChangesNothing() {
        String content = uniqueFile("alpha");
        ImportResult first = service.importFile(content);
        double duplicatesBefore = count("duplicate");

        ImportResult again = service.importFile(content);

        assertThat(again.created()).isFalse();
        assertThat(again.file().id()).isEqualTo(first.file().id());
        assertThat(count("duplicate") - duplicatesBefore).isEqualTo(1);
    }

    @Test
    void aFileThatChangedByEvenOneByteIsAnotherFile() {
        String content = uniqueFile("alpha");
        ImportResult first = service.importFile(content);

        ImportResult second = service.importFile(content.replace("generated=2026-12-31T12:00:00Z", "generated=2026-12-31T12:00:01Z"));

        assertThat(second.created()).isTrue();
        assertThat(second.file().id()).isNotEqualTo(first.file().id());
    }

    @Test
    void aFileForAProviderWeDoNotHaveIsRejected() {
        double rejectedBefore = count("rejected");

        assertThatThrownBy(() -> service.importFile(uniqueFile("ghost")))
                .isInstanceOf(SettlementFormatException.class)
                .satisfies(e -> assertThat(((SettlementFormatException) e).problems()).singleElement().asString().contains("not one of ours"));

        assertThat(count("rejected") - rejectedBefore).isEqualTo(1);
    }

    @Test
    void aFileThatCannotBeTrustedStoresNothing() {
        long before = jdbc.sql("SELECT count(*) FROM settlement_files").query(Long.class).single();
        String truncated = uniqueFile("alpha").replaceAll("END,.*\\n", "");

        assertThatThrownBy(() -> service.importFile(truncated)).isInstanceOf(SettlementFormatException.class).hasMessageContaining("nothing was imported");

        assertThat(jdbc.sql("SELECT count(*) FROM settlement_files").query(Long.class).single()).isEqualTo(before);
    }

    @Test
    void aFileForAnotherWindowThanTheOneAskedForIsRejected() {
        String content = uniqueFile("alpha");

        assertThatThrownBy(() -> service.importFile(content, new ExpectedWindow("alpha", FROM.minusSeconds(86_400), FROM)))
                .isInstanceOf(SettlementFormatException.class)
                .hasMessageContaining("nothing was imported");
        assertThatThrownBy(() -> service.importFile(content, new ExpectedWindow("bravo", FROM, TO)))
                .isInstanceOf(SettlementFormatException.class);
        assertThat(service.importFile(content, new ExpectedWindow("alpha", FROM, TO)).created()).isTrue();
    }

    @Test
    void manyRequestsForTheSameFileAtOnceImportItExactlyOnce() throws Exception {
        String content = uniqueFile("alpha");

        List<ImportResult> results = Concurrently.run(12, () -> service.importFile(content));

        assertThat(results).filteredOn(ImportResult::created).hasSize(1);
        assertThat(results.stream().map(r -> r.file().id()).distinct()).hasSize(1);
        assertThat(jdbc.sql("SELECT count(*) FROM settlement_files WHERE checksum = :c").param("c", results.get(0).file().checksum())
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void listsFilesByProviderAndLooksOneUpById() {
        ImportResult alpha = service.importFile(uniqueFile("alpha"));
        ImportResult bravo = service.importFile(uniqueFile("bravo"));

        assertThat(service.list("alpha", 200)).extracting(f -> f.id()).contains(alpha.file().id()).doesNotContain(bravo.file().id());
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(SettlementNotFoundException.class);
    }

    @Test
    void anEmptyButValidFileIsAcceptedBecauseAQuietDayIsAFile() {
        String quiet = file("alpha", FROM, TO, NOON.plusSeconds(Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100_000)), List.of());

        assertThat(service.importFile(quiet).file().lineCount()).isZero();
    }
}