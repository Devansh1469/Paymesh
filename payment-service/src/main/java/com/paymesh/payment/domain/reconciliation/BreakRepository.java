package com.paymesh.payment.domain.reconciliation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BreakRepository {

    /** What a run covers: one provider and one window. */
    record Scope(String provider, Instant from, Instant to) {}

    record ApplyResult(int found, int opened, int reopened, int cleared) {}

    record BreakStats(long open, Instant oldestOpen, Instant lastRunAt) {}

    /**
     * Records a run's findings. Must be called inside a transaction; runs over one scope are applied one after the
     * other. A new finding opens a break, one seen again stays as it is (refreshed), a CLEARED one reopens, and a
     * RESOLVED one is never touched. Open breaks of this scope that were not found are CLEARED, except ledger
     * breaks when the ledger was not checked.
     */
    ApplyResult apply(Scope scope, UUID fileId, Instant now, List<FoundBreak> found, boolean ledgerChecked);

    Optional<ReconciliationBreak> findById(UUID id);

    /** Newest first. Any filter may be null. */
    List<ReconciliationBreak> list(BreakStatus status, String provider, BreakType type, int limit);

    /** Compare-and-set OPEN to RESOLVED. @return false if the break was no longer open */
    boolean resolve(UUID id, String resolution, String resolvedBy, String note, Instant now);

    void recordAction(UUID id, ResolutionAction action, Instant now);

    BreakStats stats();
}