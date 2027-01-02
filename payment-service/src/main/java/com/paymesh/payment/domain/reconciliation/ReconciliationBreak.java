package com.paymesh.payment.domain.reconciliation;

import java.time.Instant;
import java.util.UUID;

/** A stored break. {@code expectedPaise} is our side, {@code actualPaise} the provider's (or the ledger's). */
public record ReconciliationBreak(
        UUID id,
        String key,
        String provider,
        BreakSubject subject,
        BreakType type,
        String reference,
        UUID paymentId,
        String pspReference,
        String ourState,
        Long expectedPaise,
        Long actualPaise,
        String detail,
        BreakStatus status,
        Instant windowFrom,
        Instant windowTo,
        UUID fileId,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant clearedAt,
        Instant resolvedAt,
        String resolvedBy,
        String resolution,
        String resolutionNote,
        String lastAction,
        Instant lastActionAt) {}