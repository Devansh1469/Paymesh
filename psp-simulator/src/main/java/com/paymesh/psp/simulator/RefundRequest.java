package com.paymesh.psp.simulator;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;

/**
 * {@code reference} is the caller's idempotency key for this refund. {@code chargeReference} is the
 * provider's own reference for the charge being refunded, as returned when it was approved.
 */
public record RefundRequest(
        @NotBlank @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9:._-]+") String reference,
        @NotBlank @Size(max = 128) String chargeReference,
        @Positive long amountPaise) {}