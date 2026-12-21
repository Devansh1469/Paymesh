package com.paymesh.payment.application;

/** {@code created} is false when the idempotency key had already been used and this is a replay. */
public record PaymentResult(PaymentView view, boolean created) {}