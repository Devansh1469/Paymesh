package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.domain.reconciliation.SettlementFile;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

/** Wire format for settlement files, kept apart from the domain so the API can evolve independently. */
public final class SettlementApiModels {

    private SettlementApiModels() {}

    public record FetchRequest(@NotBlank String provider, @NotNull Instant from, @NotNull Instant to) {}

    public record SettlementFileResponse(
            UUID id,
            String provider,
            Instant windowFrom,
            Instant windowTo,
            Instant generatedAt,
            String checksum,
            int lineCount,
            long chargeTotalPaise,
            long refundTotalPaise,
            Instant importedAt) {

        static SettlementFileResponse from(SettlementFile file) {
            return new SettlementFileResponse(
                    file.id(), file.provider(), file.windowFrom(), file.windowTo(), file.generatedAt(), file.checksum(),
                    file.lineCount(), file.chargeTotal().paise(), file.refundTotal().paise(), file.importedAt());
        }
    }
}