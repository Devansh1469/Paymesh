package com.paymesh.verifier.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.verifier.MutableClock;
import com.paymesh.verifier.domain.Checkpoint;
import com.paymesh.verifier.domain.CheckpointStore;
import com.paymesh.verifier.domain.LedgerAuditor;
import com.paymesh.verifier.domain.Status;
import com.paymesh.verifier.domain.VerificationReport;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class VerificationServiceTest {

    private static final LedgerAuditor EMPTY_LEDGER = new LedgerAuditor() {
        @Override
        public Totals totals() {
            return new Totals(BigDecimal.ZERO, BigDecimal.ZERO);
        }

        @Override
        public Violations unbalancedEntries(int sampleSize) {
            return Violations.NONE;
        }

        @Override
        public Violations entriesWithTooFewPostings(int sampleSize) {
            return Violations.NONE;
        }

        @Override
        public Violations orphanPostings(int sampleSize) {
            return Violations.NONE;
        }

        @Override
        public Violations invalidPostings(int sampleSize) {
            return Violations.NONE;
        }

        @Override
        public long settledUpTo(Instant cutoff) {
            return 0;
        }

        @Override
        public HistoryDigest digestUpTo(long upToSeq) {
            return new HistoryDigest(0, "0");
        }
    };

    private static final CheckpointStore NO_CHECKPOINTS = new CheckpointStore() {
        @Override
        public Optional<Checkpoint> load() {
            return Optional.empty();
        }

        @Override
        public void save(Checkpoint checkpoint) {}
    };

    private final InvariantVerifier verifier = new InvariantVerifier(
            EMPTY_LEDGER, NO_CHECKPOINTS, new MutableClock(Instant.parse("2026-01-01T10:00:00Z")), Duration.ofMinutes(5), 5);

    @Test
    void thereIsNoLatestReportBeforeTheFirstRun() {
        assertThat(new VerificationService(verifier, List.of()).latest()).isEmpty();
    }

    @Test
    void aRunIsRememberedAndHandedToEveryListener() {
        List<VerificationReport> heard = new ArrayList<>();
        VerificationService service = new VerificationService(verifier, List.of(heard::add, heard::add));

        VerificationReport report = service.runNow();

        assertThat(report.status()).isEqualTo(Status.PASS);
        assertThat(service.latest()).containsSame(report);
        assertThat(heard).containsExactly(report, report);
    }

    @Test
    void aListenerThatFailsDoesNotStopTheOthersOrTheRun() {
        List<VerificationReport> heard = new ArrayList<>();
        VerificationListener broken = report -> {
            throw new IllegalStateException("metrics backend is down");
        };
        VerificationService service = new VerificationService(verifier, List.of(broken, heard::add));

        VerificationReport report = service.runNow();

        assertThat(report.status()).isEqualTo(Status.PASS);
        assertThat(heard).hasSize(1);
    }
}