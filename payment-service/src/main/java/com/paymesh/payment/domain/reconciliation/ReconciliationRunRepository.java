package com.paymesh.payment.domain.reconciliation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReconciliationRunRepository {

    void insert(ReconciliationRun run);

    Optional<ReconciliationRun> findById(UUID id);

    /** Newest first. @param provider null for every provider */
    List<ReconciliationRun> list(String provider, int limit);
}