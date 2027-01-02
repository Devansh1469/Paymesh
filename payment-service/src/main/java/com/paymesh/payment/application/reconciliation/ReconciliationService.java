package com.paymesh.payment.application.reconciliation;

import com.paymesh.payment.domain.reconciliation.BreakRepository;
import com.paymesh.payment.domain.reconciliation.BreakRepository.ApplyResult;
import com.paymesh.payment.domain.reconciliation.BreakRepository.Scope;
import com.paymesh.payment.domain.reconciliation.ExpectedLedgerEntry;
import com.paymesh.payment.domain.reconciliation.FoundBreak;
import com.paymesh.payment.domain.reconciliation.LedgerMatcher;
import com.paymesh.payment.domain.reconciliation.LedgerReadException;
import com.paymesh.payment.domain.reconciliation.LedgerReader;
import com.paymesh.payment.domain.reconciliation.ReconciliationRun;
import com.paymesh.payment.domain.reconciliation.ReconciliationRunRepository;
import com.paymesh.payment.domain.reconciliation.ReconciliationSources;
import com.paymesh.payment.domain.reconciliation.SettlementFile;
import com.paymesh.payment.domain.reconciliation.SettlementFileRepository;
import com.paymesh.payment.domain.reconciliation.SettlementLine;
import com.paymesh.payment.domain.reconciliation.SettlementMatcher;
import com.paymesh.payment.domain.reconciliation.SettlementRecordType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reconciles one imported settlement file: compares it with our records and with the ledger, then records the
 * findings as breaks. The comparison reads without a transaction; only applying the findings is transactional.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);
    private static final int LEDGER_BATCH = 500;
    private static final int MAX_MARGIN_SECONDS = 3_600;

    private record LedgerCheck(boolean checked, List<FoundBreak> breaks) {}

    private final SettlementFileRepository files;
    private final ReconciliationSources sources;
    private final LedgerReader ledger;
    private final BreakRepository breaks;
    private final ReconciliationRunRepository runs;
    private final ReconciliationMetrics metrics;
    private final ReconciliationSettings settings;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final SettlementMatcher matcher = new SettlementMatcher();

    public ReconciliationService(
            SettlementFileRepository files,
            ReconciliationSources sources,
            LedgerReader ledger,
            BreakRepository breaks,
            ReconciliationRunRepository runs,
            ReconciliationMetrics metrics,
            ReconciliationSettings settings,
            TransactionTemplate tx,
            Clock clock) {
        this.files = files;
        this.sources = sources;
        this.ledger = ledger;
        this.breaks = breaks;
        this.runs = runs;
        this.metrics = metrics;
        this.settings = settings;
        this.tx = tx;
        this.clock = clock;
    }

    /** @param marginSeconds overrides both margins (0 to 3600), or null for the configured ones */
    public ReconciliationRun run(UUID fileId, Integer marginSeconds) {
        Duration windowMargin = settings.windowMargin();
        Duration ledgerMargin = settings.ledgerSettleMargin();
        if (marginSeconds != null) {
            if (marginSeconds < 0 || marginSeconds > MAX_MARGIN_SECONDS) {
                throw new ResolutionNotAllowedException("marginSeconds must be between 0 and " + MAX_MARGIN_SECONDS);
            }
            windowMargin = Duration.ofSeconds(marginSeconds);
            ledgerMargin = windowMargin;
        }
        SettlementFile file = files.findById(fileId)
                .orElseThrow(() -> new ReconciliationNotFoundException("settlement file", fileId));
        try {
            return reconcile(file, windowMargin, ledgerMargin, clock.instant());
        } catch (RuntimeException e) {
            metrics.runFailed();
            throw e;
        }
    }

    public ReconciliationRun getRun(UUID id) {
        return runs.findById(id).orElseThrow(() -> new ReconciliationNotFoundException("reconciliation run", id));
    }

    public List<ReconciliationRun> listRuns(String provider, int limit) {
        return runs.list(provider, Math.max(1, Math.min(limit, 200)));
    }

    private ReconciliationRun reconcile(SettlementFile file, Duration windowMargin, Duration ledgerMargin, Instant startedAt) {
        String provider = file.provider();
        List<SettlementLine> lines = files.lines(file.id());
        List<String> chargeReferences = lines.stream()
                .filter(l -> l.recordType() == SettlementRecordType.CHARGE).map(SettlementLine::merchantReference).toList();
        List<String> refundReferences = lines.stream()
                .filter(l -> l.recordType() == SettlementRecordType.REFUND).map(SettlementLine::merchantReference).toList();

        List<FoundBreak> found = new ArrayList<>(matcher.match(new SettlementMatcher.Input(
                provider, file.windowFrom(), file.windowTo(), windowMargin, lines,
                sources.chargesFor(chargeReferences), sources.refundsFor(refundReferences),
                sources.approvedAttempts(provider, file.windowFrom(), file.windowTo()),
                sources.succeededRefunds(provider, file.windowFrom(), file.windowTo()))));

        LedgerCheck ledgerCheck = checkLedger(provider, file, clock.instant().minus(ledgerMargin));
        found.addAll(ledgerCheck.breaks());

        return tx.execute(status -> {
            Instant now = clock.instant();
            ApplyResult applied = breaks.apply(new Scope(provider, file.windowFrom(), file.windowTo()), file.id(), now, found, ledgerCheck.checked());
            ReconciliationRun run = new ReconciliationRun(
                    UUID.randomUUID(), file.id(), provider, file.windowFrom(), file.windowTo(), (int) windowMargin.toSeconds(),
                    ledgerCheck.checked(), lines.size(), applied.found(), applied.opened(), applied.reopened(), applied.cleared(),
                    startedAt, now);
            runs.insert(run);
            metrics.runCompleted(ledgerCheck.checked());
            return run;
        });
    }

    private LedgerCheck checkLedger(String provider, SettlementFile file, Instant olderThan) {
        List<ExpectedLedgerEntry> expected = sources.expectedInLedger(provider, file.windowFrom(), file.windowTo(), olderThan);
        Map<String, Long> totals = new HashMap<>();
        try {
            for (int start = 0; start < expected.size(); start += LEDGER_BATCH) {
                List<String> batch = expected.subList(start, Math.min(start + LEDGER_BATCH, expected.size())).stream()
                        .map(ExpectedLedgerEntry::ledgerReference).toList();
                totals.putAll(ledger.totals(batch));
            }
        } catch (LedgerReadException e) {
            // Not looking is not the same as finding nothing, so no ledger break is raised and none is cleared.
            log.warn("the ledger could not be read; this run does not check it: {}", e.getMessage());
            return new LedgerCheck(false, List.of());
        }
        return new LedgerCheck(true, LedgerMatcher.match(provider, expected, totals));
    }
}