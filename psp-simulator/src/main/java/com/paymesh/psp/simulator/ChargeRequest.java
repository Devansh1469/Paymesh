package com.paymesh.psp.simulator;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;

/** {@code reference} is the caller's idempotency key for this attempt. */
public record ChargeRequest(
        @NotBlank @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9:._-]+") String reference,
        @Positive long amountPaise) {}