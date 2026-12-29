package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Wire format for refunds, kept apart from the domain so the API can evolve independently. */
public final class RefundApiModels {

    private RefundApiModels() {}

    public record CreateRefundRequest(@NotBlank @Size(max = 64) String merchantId, @Positive long amountPaise) {}

    /** {@code feeRefundPaise} and {@code pspReference} are set once the refund has succeeded. */
    public record RefundResponse(
            UUID id,
            UUID paymentId,
            String merchantId,
            long amountPaise,
            RefundStatus status,
            String provider,
            Long feeRefundPaise,
            String pspReference,
            String failureReason,
            Instant createdAt,
            Instant updatedAt) {

        static RefundResponse from(Refund refund) {
            return new RefundResponse(
                    refund.id(), refund.paymentId(), refund.merchantId(), refund.amount().paise(), refund.status(),
                    refund.provider(), refund.feeRefund() == null ? null : refund.feeRefund().paise(),
                    refund.pspReference(), refund.failureReason(), refund.createdAt(), refund.updatedAt());
        }
    }
}