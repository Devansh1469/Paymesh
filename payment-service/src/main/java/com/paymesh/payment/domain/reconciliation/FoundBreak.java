package com.paymesh.payment.domain.reconciliation;

import java.util.UUID;

/** A disagreement a run has just found. Stored as a {@link ReconciliationBreak}. */
public record FoundBreak(
        String provider,
        BreakSubject subject,
        BreakType type,
        String reference,
        UUID paymentId,
        String pspReference,
        String ourState,
        Long expectedPaise,
        Long actualPaise,
        String detail) {

    private static final int MAX_DETAIL = 255;

    public FoundBreak {
        detail = detail.length() > MAX_DETAIL ? detail.substring(0, MAX_DETAIL) : detail;
    }

    /** What makes two findings the same break, so re-running never duplicates one. */
    public String key() {
        return provider + "|" + subject + "|" + type + "|" + reference;
    }
}