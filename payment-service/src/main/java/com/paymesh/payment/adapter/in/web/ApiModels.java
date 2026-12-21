package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.application.PaymentView;
import com.paymesh.payment.domain.AttemptOutcome;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Wire format, kept apart from the domain so the API can evolve independently. */
public final class ApiModels {

    private ApiModels() {}

    public record CreatePaymentRequest(
            @NotBlank @Size(max = 64) String merchantId,
            @Positive long amountPaise,
            @NotNull PaymentMethod method) {}

    public record AttemptResponse(
            int attemptNumber, String provider, AttemptOutcome outcome, String detail, long latencyMillis) {}

    public record PaymentResponse(
            UUID id,
            String merchantId,
            long amountPaise,
            PaymentMethod method,
            PaymentStatus status,
            String provider,
            String failureReason,
            Instant createdAt,
            Instant updatedAt,
            List<AttemptResponse> attempts) {

        static PaymentResponse from(PaymentView view) {
            Payment p = view.payment();
            List<AttemptResponse> attempts = view.attempts().stream()
                    .map(a -> new AttemptResponse(
                            a.attemptNumber(), a.provider(), a.outcome(), a.detail(), a.latencyMillis()))
                    .toList();
            return new PaymentResponse(
                    p.id(), p.merchantId(), p.amount().paise(), p.method(), p.status(), p.provider(),
                    p.failureReason(), p.createdAt(), p.updatedAt(), attempts);
        }
    }
}