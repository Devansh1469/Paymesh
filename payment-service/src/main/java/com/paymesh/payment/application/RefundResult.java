package com.paymesh.payment.application;

import com.paymesh.payment.domain.refund.Refund;

/** {@code created} is false when the idempotency key had already been used and this is a repeat. */
public record RefundResult(Refund refund, boolean created) {}