package com.paymesh.payment.domain.reconciliation;

import java.time.Instant;
import java.util.UUID;

public record ReconciliationRun(
        UUID id,
        UUID fileId,
        String provider,
        Instant windowFrom,
        Instant windowTo,
        int marginSeconds,
        boolean ledgerChecked,
        int linesChecked,
        int found,
        int opened,
        int reopened,
        int cleared,
        Instant startedAt,
        Instant finishedAt) {}