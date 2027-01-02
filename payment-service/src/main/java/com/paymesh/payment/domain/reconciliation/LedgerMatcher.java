package com.paymesh.payment.domain.reconciliation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Compares what we recorded as succeeded with what the ledger holds. Pure. */
public final class LedgerMatcher {

    private LedgerMatcher() {}

    public static List<FoundBreak> match(String provider, List<ExpectedLedgerEntry> expected, Map<String, Long> ledgerTotals) {
        List<FoundBreak> found = new ArrayList<>();
        for (ExpectedLedgerEntry entry : expected) {
            Long total = ledgerTotals.get(entry.ledgerReference());
            long ours = entry.amount().paise();
            if (total == null) {
                found.add(new FoundBreak(provider, entry.subject(), BreakType.MISSING_IN_LEDGER, entry.reference(), entry.paymentId(),
                        null, null, ours, null,
                        "we recorded a success of %d paise but the ledger has no entry %s".formatted(ours, entry.ledgerReference())));
            } else if (total != ours) {
                found.add(new FoundBreak(provider, entry.subject(), BreakType.LEDGER_AMOUNT_MISMATCH, entry.reference(), entry.paymentId(),
                        null, null, ours, total,
                        "we recorded %d paise but the ledger entry %s holds %d".formatted(ours, entry.ledgerReference(), total)));
            }
        }
        return found;
    }
}