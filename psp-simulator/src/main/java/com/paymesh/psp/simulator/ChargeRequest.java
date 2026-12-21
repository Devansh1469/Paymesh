package com.paymesh.psp.simulator;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** {@code reference} is the caller's idempotency key for this attempt. */
public record ChargeRequest(
        @NotBlank @Size(max = 128) String reference,
        @Positive long amountPaise) {}