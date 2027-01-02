package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.domain.reconciliation.BreakStatus;
import com.paymesh.payment.domain.reconciliation.BreakSubject;
import com.paymesh.payment.domain.reconciliation.BreakType;
import com.paymesh.payment.domain.reconciliation.ReconciliationBreak;
import com.paymesh.payment.domain.reconciliation.ReconciliationRun;
import com.paymesh.payment.domain.reconciliation.ResolutionAction;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class ReconciliationApiModels {

    private ReconciliationApiModels() {}

    public record RunRequest(@NotNull UUID settlementFileId, @Min(0) @Max(3600) Integer marginSeconds) {}

    public record ResolveRequest(@NotNull ResolutionAction action, @Size(max = 500) String note, @NotNull @Size(min = 1, max = 64) String resolvedBy) {}

    public record RunResponse(
            UUID id, UUID settlementFileId, String provider, Instant windowFrom, Instant windowTo, int marginSeconds,
            boolean ledgerChecked, int linesChecked, int found, int opened, int reopened, int cleared,
            Instant startedAt, Instant finishedAt) {

        static RunResponse from(ReconciliationRun r) {
            return new RunResponse(r.id(), r.fileId(), r.provider(), r.windowFrom(), r.windowTo(), r.marginSeconds(),
                    r.ledgerChecked(), r.linesChecked(), r.found(), r.opened(), r.reopened(), r.cleared(), r.startedAt(), r.finishedAt());
        }
    }

    public record BreakResponse(
            UUID id, String provider, BreakSubject subject, BreakType type, String reference, UUID paymentId, String pspReference,
            String ourState, Long expectedPaise, Long actualPaise, String detail, BreakStatus status, Instant windowFrom,
            Instant windowTo, Instant firstSeenAt, Instant lastSeenAt, Instant clearedAt, Instant resolvedAt, String resolvedBy,
            String resolution, String resolutionNote, String lastAction, Instant lastActionAt) {

        static BreakResponse from(ReconciliationBreak b) {
            return new BreakResponse(b.id(), b.provider(), b.subject(), b.type(), b.reference(), b.paymentId(), b.pspReference(),
                    b.ourState(), b.expectedPaise(), b.actualPaise(), b.detail(), b.status(), b.windowFrom(), b.windowTo(),
                    b.firstSeenAt(), b.lastSeenAt(), b.clearedAt(), b.resolvedAt(), b.resolvedBy(), b.resolution(),
                    b.resolutionNote(), b.lastAction(), b.lastActionAt());
        }
    }
}