package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.reconciliation.ParsedSettlement;
import com.paymesh.payment.domain.reconciliation.SettlementFile;
import com.paymesh.payment.domain.reconciliation.SettlementFileRepository;
import com.paymesh.payment.domain.reconciliation.SettlementFileRepository.StoredFile;
import com.paymesh.payment.domain.reconciliation.SettlementLine;
import com.paymesh.payment.domain.reconciliation.SettlementRecordType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class JdbcSettlementFileRepositoryTest extends PostgresTestSupport {

    private static final Instant FROM = Instant.parse("2026-12-31T00:00:00Z");
    private static final Instant TO = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");

    @Autowired
    private SettlementFileRepository repository;

    @Autowired
    private TransactionTemplate tx;

    // A unique provider name per test keeps each test's files separate in the shared database.
    private final String provider = "p-" + UUID.randomUUID().toString().substring(0, 8);

    private SettlementLine charge(String reference, long paise, String at) {
        return new SettlementLine(SettlementRecordType.CHARGE, reference, "sim_" + reference, Money.ofPaise(paise), Instant.parse(at));
    }

    private SettlementLine refund(String reference, long paise, String at) {
        return new SettlementLine(SettlementRecordType.REFUND, reference, "simref_" + reference, Money.ofPaise(paise), Instant.parse(at));
    }

    private ParsedSettlement parsed(String forProvider, List<SettlementLine> lines) {
        long charges = lines.stream().filter(l -> l.recordType() == SettlementRecordType.CHARGE).mapToLong(l -> l.amount().paise()).sum();
        long refunds = lines.stream().filter(l -> l.recordType() == SettlementRecordType.REFUND).mapToLong(l -> l.amount().paise()).sum();
        return new ParsedSettlement(forProvider, FROM, TO, NOW, lines, Money.ofPaise(charges), Money.ofPaise(refunds));
    }

    private StoredFile store(ParsedSettlement parsed, String checksum) {
        return tx.execute(status -> repository.store(parsed, checksum, UUID.randomUUID(), NOW));
    }

    private static String checksum(String seed) {
        return (seed + "0".repeat(64)).substring(0, 64);
    }

    @Test
    void storesAFileAndAllItsLines() {
        ParsedSettlement parsed = parsed(provider, List.of(
                charge("a:1", 49_900, "2026-12-31T09:58:12.123Z"), refund("r-1", 5_000, "2026-12-31T09:59:00Z")));

        StoredFile stored = store(parsed, checksum("one"));

        assertThat(stored.created()).isTrue();
        SettlementFile file = repository.findById(stored.file().id()).orElseThrow();
        assertThat(file).isEqualTo(stored.file());
        assertThat(file.provider()).isEqualTo(provider);
        assertThat(file.lineCount()).isEqualTo(2);
        assertThat(file.chargeTotal()).isEqualTo(Money.ofPaise(49_900));
        assertThat(file.refundTotal()).isEqualTo(Money.ofPaise(5_000));
        assertThat(repository.lines(file.id())).containsExactlyElementsOf(parsed.lines());
    }

    @Test
    void storingTheSameFileAgainReturnsTheOriginalAndWritesNothing() {
        ParsedSettlement parsed = parsed(provider, List.of(charge("a:1", 100, "2026-12-31T09:58:12.123Z")));
        StoredFile first = store(parsed, checksum("same"));

        StoredFile again = store(parsed, checksum("same"));

        assertThat(again.created()).isFalse();
        assertThat(again.file().id()).isEqualTo(first.file().id());
        assertThat(repository.lines(first.file().id())).hasSize(1); // the lines were not written a second time
        assertThat(repository.list(provider, 10)).hasSize(1);
    }

    @Test
    void theSameBytesFromAnotherProviderAreADifferentFile() {
        String other = provider + "x";
        StoredFile first = store(parsed(provider, List.of(charge("a:1", 100, "2026-12-31T09:58:12Z"))), checksum("shared"));

        StoredFile second = store(parsed(other, List.of(charge("a:1", 100, "2026-12-31T09:58:12Z"))), checksum("shared"));

        assertThat(second.created()).isTrue();
        assertThat(second.file().id()).isNotEqualTo(first.file().id());
    }

    @Test
    void aFailurePartWayThroughLeavesNothingBehind() {
        // Built by hand, bypassing the parser, so the database has to be the one to refuse the duplicate line.
        SettlementLine line = charge("dup:1", 100, "2026-12-31T09:58:12Z");
        ParsedSettlement broken = parsed(provider, List.of(line, line));
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> repository.store(broken, checksum("broken"), id, NOW)))
                .hasStackTraceContaining("settlement_lines_reference_unique");

        assertThat(repository.findById(id)).isEmpty();
        assertThat(repository.list(provider, 10)).isEmpty();
    }

    @Test
    void listsNewestFirstAndRespectsTheLimitAndTheProviderFilter() {
        ParsedSettlement parsed = parsed(provider, List.of());
        UUID first = tx.execute(status -> repository.store(parsed, checksum("1"), UUID.randomUUID(), NOW).file().id());
        UUID second = tx.execute(status -> repository.store(parsed, checksum("2"), UUID.randomUUID(), NOW.plusSeconds(60)).file().id());
        tx.execute(status -> repository.store(parsed(provider + "y", List.of()), checksum("3"), UUID.randomUUID(), NOW.plusSeconds(120)));

        assertThat(repository.list(provider, 10)).extracting(SettlementFile::id).containsExactly(second, first);
        assertThat(repository.list(provider, 1)).extracting(SettlementFile::id).containsExactly(second);
        assertThat(repository.list(null, 1000)).extracting(SettlementFile::provider).contains(provider, provider + "y");
    }

    @Test
    void linesComeBackInTheOrderTheyHappened() {
        ParsedSettlement parsed = parsed(provider, List.of(
                charge("late:1", 100, "2026-12-31T20:00:00Z"), charge("early:1", 100, "2026-12-31T01:00:00Z")));
        StoredFile stored = store(parsed, checksum("order"));

        assertThat(repository.lines(stored.file().id())).extracting(SettlementLine::merchantReference).containsExactly("early:1", "late:1");
    }

    @Test
    void anUnknownFileIsEmpty() {
        assertThat(repository.findById(UUID.randomUUID())).isEmpty();
        assertThat(repository.lines(UUID.randomUUID())).isEmpty();
    }
}