package com.paymesh.payment.domain.refund;

/** A refund leased for processing. {@code attempts} already counts the attempt this claim represents. */
public record ClaimedRefund(Refund refund, int attempts) {}