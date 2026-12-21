package com.paymesh.payment.domain.provider;

/**
 * What a PSP answered. Approved and Declined are final answers. Only Unavailable justifies
 * trying another PSP: after a decline, a second charge elsewhere could double-charge the customer.
 *
 * <p>Caveat for later phases: Unavailable after a timeout may still have charged. That window
 * is what reconciliation exists to close.
 */
public sealed interface ChargeOutcome {

    record Approved(String pspReference) implements ChargeOutcome {}

    record Declined(String reason) implements ChargeOutcome {}

    record Unavailable(String reason) implements ChargeOutcome {}

    default boolean shouldFailOver() {
        return this instanceof Unavailable;
    }
}