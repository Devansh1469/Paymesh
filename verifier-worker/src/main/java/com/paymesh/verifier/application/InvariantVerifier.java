package com.paymesh.verifier.application;

import com.paymesh.verifier.domain.Check;
import com.paymesh.verifier.domain.CheckResult;
import com.paymesh.verifier.domain.Checkpoint;
import com.paymesh.verifier.domain.CheckpointStore;
import com.paymesh.verifier.domain.LedgerAuditor;
import com.paymesh.verifier.domain.LedgerAuditor.HistoryDigest;
import com.paymesh.verifier.domain.LedgerAuditor.Totals;
import com.paymesh.verifier.domain.LedgerAuditor.Violations;
import com.paymesh.verifier.domain.VerificationReport;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs every check against the ledger. A check that cannot run is reported as ERROR and never as
 * a pass, so a broken verifier can never look like a healthy ledger.
 */
public final class InvariantVerifier {

    private static final Logger log = LoggerFactory.getLogger(InvariantVerifier.class);

    private final LedgerAuditor auditor;
    private final CheckpointStore checkpoints;
    private final Clock clock;
    private final Duration settleMargin;
    private final int sampleSize;

    public InvariantVerifier(
            LedgerAuditor auditor, CheckpointStore checkpoints, Clock clock, Duration settleMargin, int sampleSize) {
        this.auditor = auditor;
        this.checkpoints = checkpoints;
        this.clock = clock;
        this.settleMargin = settleMargin;
        this.sampleSize = sampleSize;
    }

    public VerificationReport run() {
        Instant startedAt = clock.instant();
        List<CheckResult> results = List.of(
                guarded(Check.GLOBAL_BALANCE, this::globalBalance),
                guarded(Check.ENTRY_BALANCE, () -> fromViolations(
                        Check.ENTRY_BALANCE, auditor.unbalancedEntries(sampleSize), "entries do not balance")),
                guarded(Check.ENTRY_POSTINGS, () -> fromViolations(
                        Check.ENTRY_POSTINGS, auditor.entriesWithTooFewPostings(sampleSize), "entries have fewer than two postings")),
                guarded(Check.ORPHAN_POSTINGS, () -> fromViolations(
                        Check.ORPHAN_POSTINGS, auditor.orphanPostings(sampleSize), "postings point at something that does not exist")),
                guarded(Check.POSTING_VALIDITY, () -> fromViolations(
                        Check.POSTING_VALIDITY, auditor.invalidPostings(sampleSize), "postings have an invalid amount or direction")),
                guarded(Check.HISTORY_INTACT, this::history));
        return new VerificationReport(startedAt, Duration.between(startedAt, clock.instant()), results);
    }

    private CheckResult guarded(Check check, Supplier<CheckResult> body) {
        try {
            return body.get();
        } catch (RuntimeException e) {
            log.warn("check {} could not run: {}", check, e.toString());
            return CheckResult.error(check, "could not run: " + e.getMessage());
        }
    }

    private CheckResult globalBalance() {
        Totals totals = auditor.totals();
        if (totals.debits().compareTo(totals.credits()) == 0) {
            return CheckResult.pass(Check.GLOBAL_BALANCE, "debits and credits are both %s paise".formatted(totals.debits().toPlainString()));
        }
        return CheckResult.fail(
                Check.GLOBAL_BALANCE,
                1,
                "debits %s and credits %s differ by %s paise".formatted(
                        totals.debits().toPlainString(),
                        totals.credits().toPlainString(),
                        totals.debits().subtract(totals.credits()).toPlainString()),
                List.of());
    }

    private CheckResult fromViolations(Check check, Violations violations, String what) {
        if (violations.count() == 0) {
            return CheckResult.pass(check, "none found");
        }
        return CheckResult.fail(check, violations.count(), violations.count() + " " + what, violations.examples());
    }

    /**
     * Compares today's digest of the already-checkpointed entries with the digest taken back then.
     * Any entry that was edited, removed, or slipped in underneath makes them differ. Only when
     * that holds does the checkpoint move forward, so after a failure the evidence is kept and the
     * alarm keeps firing until someone investigates.
     */
    private CheckResult history() {
        Optional<Checkpoint> previous = checkpoints.load();
        if (previous.isPresent()) {
            Checkpoint taken = previous.get();
            HistoryDigest now = auditor.digestUpTo(taken.upToSeq());
            if (now.entries() != taken.entries() || !now.digest().equals(taken.digest())) {
                return CheckResult.fail(
                        Check.HISTORY_INTACT,
                        1,
                        "entries up to #%d no longer match the checkpoint taken at %s: %d entries then, %d now"
                                .formatted(taken.upToSeq(), taken.takenAt(), taken.entries(), now.entries()),
                        List.of("checkpoint digest " + taken.digest(), "current digest    " + now.digest()));
            }
        }

        long covered = previous.map(Checkpoint::upToSeq).orElse(0L);
        long settled = auditor.settledUpTo(clock.instant().minus(settleMargin));
        if (settled > covered) {
            HistoryDigest digest = auditor.digestUpTo(settled);
            checkpoints.save(new Checkpoint(settled, digest.entries(), digest.digest(), clock.instant()));
            covered = settled;
        }
        return CheckResult.pass(
                Check.HISTORY_INTACT,
                covered == 0
                        ? "no settled entries to checkpoint yet"
                        : "entries up to #%d are unchanged since their checkpoint".formatted(covered));
    }
}