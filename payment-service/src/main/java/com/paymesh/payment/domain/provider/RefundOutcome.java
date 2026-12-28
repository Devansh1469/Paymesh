package com.paymesh.payment.domain.provider;

/**
 * What a provider answered to a refund. Only {@link Unavailable} is worth trying again. A refund can
 * never go to another provider: money comes back the way it went in.
 */
public sealed interface RefundOutcome {

    record Refunded(String pspReference) implements RefundOutcome {}

    /** The provider refused for good (no such charge, more than is left, or refunds are not supported). */
    record Rejected(String reason) implements RefundOutcome {}

    /** No usable answer (outage, timeout, an open circuit). Safe to retry. */
    record Unavailable(String reason) implements RefundOutcome {}
}