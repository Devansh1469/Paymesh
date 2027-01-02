package com.paymesh.payment.domain.reconciliation;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Read-only view of our own records, shaped for reconciliation. */
public interface ReconciliationSources {

    /** Our record of each charge reference. A reference with no payment behind it is absent. */
    Map<String, OurCharge> chargesFor(Collection<String> references);

    /** Our record of each refund reference (a refund id or a reversal). An unknown reference is absent. */
    Map<String, OurRefund> refundsFor(Collection<String> references);

    List<OurCharge> approvedAttempts(String provider, Instant from, Instant to);

    /** Succeeded refunds, including reversals. */
    List<OurRefund> succeededRefunds(String provider, Instant from, Instant to);

    /** Payments and refunds that succeeded in the window, at least as old as {@code olderThan}. */
    List<ExpectedLedgerEntry> expectedInLedger(String provider, Instant from, Instant to, Instant olderThan);
}