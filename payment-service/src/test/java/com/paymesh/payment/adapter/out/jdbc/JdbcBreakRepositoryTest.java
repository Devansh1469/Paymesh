package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.payment.Concurrently;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.reconciliation.BreakRepository;
import com.paymesh.payment.domain.reconciliation.BreakRepository.ApplyResult;
import com.paymesh.payment.domain.reconciliation.BreakRepository.Scope;
import com.paymesh.payment.domain.reconciliation.BreakStatus;
import com.paymesh.payment.domain.reconciliation.BreakSubject;
import com.paymesh.payment.domain.reconciliation.BreakType;
import com.paymesh.payment.domain.reconciliation.FoundBreak;
import com.paymesh.payment.domain.reconciliation.ReconciliationBreak;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

class JdbcBreakRepositoryTest extends PostgresTestSupport {

    @Autowired
    private BreakRepository breaks;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private JdbcClient jdbc;

    private final String provider = "p-" + UUID.randomUUID().toString().substring(0, 8);
    private final Instant from = Instant.parse("2026-12-31T00:00:00Z");
    private final Instant to = Instant.parse("2027-01-01T00:00:00Z");
    private final Scope scope = new Scope(provider, from, to);
    private UUID fileId;

    @org.junit.jupiter.api.BeforeEach
    void createFile() {
        fileId = insertFile();
    }

    private UUID insertFile() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO settlement_files (id, provider, window_from, window_to, generated_at, checksum, line_count,
                                                      charge_total_paise, refund_total_paise, imported_at)
                        VALUES (:id, :provider, :from, :to, :at, :checksum, 0, 0, 0, :at)
                        """)
                .param("id", id).param("provider", provider).param("from", from.atOffset(java.time.ZoneOffset.UTC))
                .param("to", to.atOffset(java.time.ZoneOffset.UTC)).param("at", OffsetDateTime.now())
                .param("checksum", id.toString().replace("-", "") + "0".repeat(32)).update();
        return id;
    }

    private FoundBreak finding(BreakType type, String reference) {
        return new FoundBreak(provider, BreakSubject.CHARGE, type, reference, UUID.randomUUID(), "sim_" + reference, "UNAVAILABLE", 100L, 100L, "test " + type);
    }

    private ApplyResult apply(boolean ledgerChecked, FoundBreak... found) {
        return tx.execute(status -> breaks.apply(scope, fileId, Instant.now(), List.of(found), ledgerChecked));
    }

    private ReconciliationBreak stored(FoundBreak finding) {
        return breaks.list(null, provider, null, 200).stream().filter(b -> b.key().equals(finding.key())).findFirst().orElseThrow();
    }

    @Test
    void aNewFindingOpensABreakAndFindingItAgainChangesNothingExceptWhenItWasLastSeen() {
        FoundBreak finding = finding(BreakType.UNCONFIRMED, "a:1");

        ApplyResult first = apply(true, finding);
        ReconciliationBreak opened = stored(finding);
        ApplyResult again = apply(true, finding);

        assertThat(first.opened()).isEqualTo(1);
        assertThat(opened.status()).isEqualTo(BreakStatus.OPEN);
        assertThat(opened.key()).isEqualTo(provider + "|CHARGE|UNCONFIRMED|a:1");
        assertThat(again).isEqualTo(new ApplyResult(1, 0, 0, 0));
        assertThat(breaks.list(null, provider, null, 200)).hasSize(1);
        assertThat(stored(finding).id()).isEqualTo(opened.id());
        assertThat(stored(finding).lastSeenAt()).isAfterOrEqualTo(opened.lastSeenAt());
    }

    @Test
    void aBreakThatIsNoLongerFoundIsClearedAndComesBackIfItReturns() {
        FoundBreak kept = finding(BreakType.UNCONFIRMED, "kept:1");
        FoundBreak healed = finding(BreakType.UNKNOWN, "healed:1");
        apply(true, kept, healed);

        ApplyResult cleared = apply(true, kept);

        assertThat(cleared.cleared()).isEqualTo(1);
        assertThat(stored(healed).status()).isEqualTo(BreakStatus.CLEARED);
        assertThat(stored(healed).clearedAt()).isNotNull();
        assertThat(stored(kept).status()).isEqualTo(BreakStatus.OPEN);

        ApplyResult returned = apply(true, kept, healed);

        assertThat(returned.reopened()).isEqualTo(1);
        assertThat(stored(healed).status()).isEqualTo(BreakStatus.OPEN);
        assertThat(stored(healed).clearedAt()).isNull();
    }

    @Test
    void aResolvedBreakIsNeverReopenedOrClearedByALaterRun() {
        FoundBreak finding = finding(BreakType.UNCONFIRMED, "decided:1");
        apply(true, finding);
        UUID id = stored(finding).id();
        assertThat(breaks.resolve(id, "ACKNOWLEDGED", "alice", "seen it", Instant.now())).isTrue();

        ApplyResult found = apply(true, finding);
        ApplyResult notFound = apply(true);

        assertThat(found.opened() + found.reopened()).isZero();
        assertThat(notFound.cleared()).isZero();
        assertThat(stored(finding).status()).isEqualTo(BreakStatus.RESOLVED);
        assertThat(stored(finding).resolvedBy()).isEqualTo("alice");
        assertThat(stored(finding).resolutionNote()).isEqualTo("seen it");
    }

    @Test
    void aBreakCanOnlyBeResolvedOnce() {
        FoundBreak finding = finding(BreakType.UNCONFIRMED, "once:1");
        apply(true, finding);
        UUID id = stored(finding).id();

        assertThat(breaks.resolve(id, "ACKNOWLEDGED", "alice", "first", Instant.now())).isTrue();
        assertThat(breaks.resolve(id, "REVERSED", "bob", "second", Instant.now())).isFalse();
        assertThat(stored(finding).resolvedBy()).isEqualTo("alice");
    }

    @Test
    void aRunThatCouldNotReadTheLedgerNeitherClearsNorRaisesLedgerBreaks() {
        FoundBreak ledger = finding(BreakType.MISSING_IN_LEDGER, "ledger:1");
        FoundBreak settlement = finding(BreakType.UNKNOWN, "settlement:1");
        apply(true, ledger, settlement);

        ApplyResult blind = apply(false); // neither is found, but the ledger was not checked

        assertThat(blind.cleared()).isEqualTo(1);
        assertThat(stored(settlement).status()).isEqualTo(BreakStatus.CLEARED);
        assertThat(stored(ledger).status()).isEqualTo(BreakStatus.OPEN);

        apply(true);
        assertThat(stored(ledger).status()).isEqualTo(BreakStatus.CLEARED);
    }

    @Test
    void aRunOnlyClearsBreaksOfItsOwnScope() {
        FoundBreak finding = finding(BreakType.UNKNOWN, "scoped:1");
        apply(true, finding);
        Scope other = new Scope(provider, from.plusSeconds(3_600), to);

        tx.executeWithoutResult(status -> breaks.apply(other, fileId, Instant.now(), List.of(), true));

        assertThat(stored(finding).status()).isEqualTo(BreakStatus.OPEN);
    }

    @Test
    void concurrentRunsOverOneScopeNeverDuplicateABreak() throws Exception {
        FoundBreak finding = finding(BreakType.UNCONFIRMED, "race:1");

        List<ApplyResult> results = Concurrently.run(8, () -> apply(true, finding));

        assertThat(breaks.list(null, provider, null, 200)).hasSize(1);
        assertThat(results.stream().mapToInt(ApplyResult::opened).sum()).isEqualTo(1);
    }

    @Test
    void listsCanBeFilteredAndStatsCountOpenBreaks() {
        FoundBreak charge = finding(BreakType.UNCONFIRMED, "f:1");
        FoundBreak unknown = finding(BreakType.UNKNOWN, "f:2");
        long before = breaks.stats().open();
        apply(true, charge, unknown);
        UUID id = stored(unknown).id();
        breaks.resolve(id, "ACKNOWLEDGED", "alice", "note", Instant.now());

        assertThat(breaks.list(BreakStatus.OPEN, provider, null, 10)).extracting(ReconciliationBreak::reference).containsExactly("f:1");
        assertThat(breaks.list(null, provider, BreakType.UNKNOWN, 10)).extracting(ReconciliationBreak::reference).containsExactly("f:2");
        assertThat(breaks.stats().open()).isEqualTo(before + 1);
        assertThat(breaks.stats().oldestOpen()).isNotNull();
    }
}