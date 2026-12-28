package com.paymesh.verifier.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.verifier.MutableClock;
import com.paymesh.verifier.domain.Check;
import com.paymesh.verifier.domain.CheckResult;
import com.paymesh.verifier.domain.Checkpoint;
import com.paymesh.verifier.domain.CheckpointStore;
import com.paymesh.verifier.domain.LedgerAuditor;
import com.paymesh.verifier.domain.Status;
import com.paymesh.verifier.domain.VerificationReport;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class InvariantVerifierTest {

    /** A ledger in memory that digests its entries the way the real one does, so tampering can be simulated. */
    private static final class FakeAuditor implements LedgerAuditor {
        record Entry(long seq, Instant createdAt, String content) {}

        final List<Entry> entries = new ArrayList<>();
        Totals totals = new Totals(BigDecimal.TEN, BigDecimal.TEN);
        Violations unbalanced = Violations.NONE;
        Violations tooFew = Violations.NONE;
        Violations orphans = Violations.NONE;
        Violations invalid = Violations.NONE;
        boolean orphanCheckThrows;

        void add(long seq, Instant createdAt, String content) {
            entries.add(new Entry(seq, createdAt, content));
        }

        void rewrite(long seq, String content) {
            entries.replaceAll(e -> e.seq() == seq ? new Entry(seq, e.createdAt(), content) : e);
        }

        @Override
        public Totals totals() {
            return totals;
        }

        @Override
        public Violations unbalancedEntries(int sampleSize) {
            return unbalanced;
        }

        @Override
        public Violations entriesWithTooFewPostings(int sampleSize) {
            return tooFew;
        }

        @Override
        public Violations orphanPostings(int sampleSize) {
            if (orphanCheckThrows) {
                throw new IllegalStateException("database unreachable");
            }
            return orphans;
        }

        @Override
        public Violations invalidPostings(int sampleSize) {
            return invalid;
        }

        @Override
        public long settledUpTo(Instant cutoff) {
            return entries.stream().filter(e -> !e.createdAt().isAfter(cutoff)).mapToLong(Entry::seq).max().orElse(0);
        }

        @Override
        public HistoryDigest digestUpTo(long upToSeq) {
            List<Entry> covered = entries.stream().filter(e -> e.seq() <= upToSeq).toList();
            BigInteger sum = covered.stream()
                    .map(e -> BigInteger.valueOf(e.content().hashCode()))
                    .reduce(BigInteger.ZERO, BigInteger::add);
            return new HistoryDigest(covered.size(), sum.toString());
        }
    }

    private static final class InMemoryCheckpoints implements CheckpointStore {
        Optional<Checkpoint> value = Optional.empty();
        boolean unreadable;

        @Override
        public Optional<Checkpoint> load() {
            if (unreadable) {
                throw new IllegalStateException("cannot read the checkpoint file");
            }
            return value;
        }

        @Override
        public void save(Checkpoint checkpoint) {
            value = Optional.of(checkpoint);
        }
    }

    private static final Duration MARGIN = Duration.ofMinutes(5);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final FakeAuditor ledger = new FakeAuditor();
    private final InMemoryCheckpoints checkpoints = new InMemoryCheckpoints();
    private final InvariantVerifier verifier = new InvariantVerifier(ledger, checkpoints, clock, MARGIN, 5);

    private Instant minutesAgo(long minutes) {
        return clock.instant().minus(Duration.ofMinutes(minutes));
    }

    private static CheckResult result(VerificationReport report, Check check) {
        return report.results().stream().filter(r -> r.check() == check).findFirst().orElseThrow();
    }

    @Test
    void aHealthyLedgerPassesEveryCheck() {
        ledger.add(1, minutesAgo(30), "a");

        VerificationReport report = verifier.run();

        assertThat(report.status()).isEqualTo(Status.PASS);
        assertThat(report.results()).hasSize(Check.values().length).allMatch(r -> r.status() == Status.PASS);
    }

    @Test
    void anEmptyLedgerPasses() {
        VerificationReport report = verifier.run();

        assertThat(report.status()).isEqualTo(Status.PASS);
        assertThat(result(report, Check.HISTORY_INTACT).detail()).contains("no settled entries");
    }

    @Test
    void totalsThatDoNotMatchFailTheGlobalBalanceCheck() {
        ledger.totals = new LedgerAuditor.Totals(new BigDecimal("1000"), new BigDecimal("900"));

        VerificationReport report = verifier.run();

        assertThat(report.status()).isEqualTo(Status.FAIL);
        assertThat(result(report, Check.GLOBAL_BALANCE).status()).isEqualTo(Status.FAIL);
        assertThat(result(report, Check.GLOBAL_BALANCE).detail()).contains("differ by 100 paise");
    }

    @Test
    void eachViolationKindFailsItsOwnCheckWithExamples() {
        ledger.unbalanced = new LedgerAuditor.Violations(2, List.of("entry-1 (off by 500 paise)"));
        ledger.tooFew = new LedgerAuditor.Violations(1, List.of("entry-2 (1 postings)"));
        ledger.orphans = new LedgerAuditor.Violations(3, List.of("posting 7 -> missing entry"));
        ledger.invalid = new LedgerAuditor.Violations(1, List.of("posting 9 (DEBIT 0 paise)"));

        VerificationReport report = verifier.run();

        assertThat(result(report, Check.ENTRY_BALANCE)).satisfies(r -> {
            assertThat(r.status()).isEqualTo(Status.FAIL);
            assertThat(r.violations()).isEqualTo(2);
            assertThat(r.examples()).containsExactly("entry-1 (off by 500 paise)");
        });
        assertThat(result(report, Check.ENTRY_POSTINGS).status()).isEqualTo(Status.FAIL);
        assertThat(result(report, Check.ORPHAN_POSTINGS).violations()).isEqualTo(3);
        assertThat(result(report, Check.POSTING_VALIDITY).status()).isEqualTo(Status.FAIL);
        assertThat(result(report, Check.GLOBAL_BALANCE).status()).isEqualTo(Status.PASS);
    }

    @Test
    void aCheckThatCannotRunIsAnErrorAndNeverAPass() {
        ledger.orphanCheckThrows = true;

        VerificationReport report = verifier.run();

        assertThat(result(report, Check.ORPHAN_POSTINGS).status()).isEqualTo(Status.ERROR);
        assertThat(report.status()).isEqualTo(Status.ERROR);
        assertThat(result(report, Check.GLOBAL_BALANCE).status()).isEqualTo(Status.PASS); // the rest still ran
    }

    @Test
    void aViolationOutranksACheckThatCouldNotRun() {
        ledger.orphanCheckThrows = true;
        ledger.unbalanced = new LedgerAuditor.Violations(1, List.of("entry-1"));

        assertThat(verifier.run().status()).isEqualTo(Status.FAIL);
    }

    // ---- history -----------------------------------------------------------------------------

    @Test
    void theFirstRunCheckpointsTheSettledEntries() {
        ledger.add(1, minutesAgo(30), "a");
        ledger.add(2, minutesAgo(20), "b");

        verifier.run();

        assertThat(checkpoints.value).get().satisfies(cp -> {
            assertThat(cp.upToSeq()).isEqualTo(2);
            assertThat(cp.entries()).isEqualTo(2);
        });
    }

    @Test
    void entriesNewerThanTheSettleMarginAreNotCheckpointedYet() {
        ledger.add(1, minutesAgo(30), "a");
        ledger.add(2, minutesAgo(1), "b"); // might still be mid-commit

        verifier.run();

        assertThat(checkpoints.value).get().extracting(Checkpoint::upToSeq).isEqualTo(1L);
    }

    @Test
    void anUnchangedHistoryStaysIntactAsTheLedgerGrowsAndTheCheckpointFollows() {
        ledger.add(1, minutesAgo(30), "a");
        verifier.run();

        ledger.add(2, clock.instant(), "b");
        clock.advance(Duration.ofMinutes(10));
        VerificationReport report = verifier.run();

        assertThat(report.status()).isEqualTo(Status.PASS);
        assertThat(checkpoints.value).get().extracting(Checkpoint::upToSeq).isEqualTo(2L);
    }

    @Test
    void aRewrittenEntryIsDetectedEvenThoughNothingElseLooksWrong() {
        ledger.add(1, minutesAgo(30), "debit 100 / credit 100");
        verifier.run();
        Checkpoint before = checkpoints.value.orElseThrow();

        ledger.rewrite(1, "debit 200 / credit 200"); // still balanced, so every arithmetic check passes
        VerificationReport report = verifier.run();

        assertThat(report.status()).isEqualTo(Status.FAIL);
        assertThat(result(report, Check.GLOBAL_BALANCE).status()).isEqualTo(Status.PASS);
        assertThat(result(report, Check.ENTRY_BALANCE).status()).isEqualTo(Status.PASS);
        assertThat(result(report, Check.HISTORY_INTACT).status()).isEqualTo(Status.FAIL);
        assertThat(checkpoints.value).contains(before); // the evidence is kept
    }

    @Test
    void aDeletedEntryIsDetected() {
        ledger.add(1, minutesAgo(30), "a");
        ledger.add(2, minutesAgo(20), "b");
        verifier.run();

        ledger.entries.removeIf(e -> e.seq() == 1);

        VerificationReport report = verifier.run();

        assertThat(result(report, Check.HISTORY_INTACT).status()).isEqualTo(Status.FAIL);
        assertThat(result(report, Check.HISTORY_INTACT).detail()).contains("2 entries then, 1 now");
    }

    @Test
    void anEntrySlippedInBehindTheCheckpointIsDetected() {
        ledger.add(1, minutesAgo(30), "a");
        ledger.add(3, minutesAgo(20), "c");
        verifier.run();

        ledger.add(2, minutesAgo(25), "forged"); // a sequence number below the checkpoint

        assertThat(result(verifier.run(), Check.HISTORY_INTACT).status()).isEqualTo(Status.FAIL);
    }

    @Test
    void theAlarmKeepsFiringUntilTheDataIsRestored() {
        ledger.add(1, minutesAgo(30), "original");
        verifier.run();
        ledger.rewrite(1, "tampered");

        assertThat(verifier.run().status()).isEqualTo(Status.FAIL);
        assertThat(verifier.run().status()).isEqualTo(Status.FAIL); // not reset by looking at it again

        ledger.rewrite(1, "original");

        assertThat(verifier.run().status()).isEqualTo(Status.PASS);
    }

    @Test
    void anUnreadableCheckpointIsAnErrorNotASilentFreshStart() {
        ledger.add(1, minutesAgo(30), "a");
        verifier.run();
        checkpoints.unreadable = true;

        VerificationReport report = verifier.run();

        assertThat(result(report, Check.HISTORY_INTACT).status()).isEqualTo(Status.ERROR);
        assertThat(report.status()).isEqualTo(Status.ERROR);
    }
}