package com.paymesh.payment.domain.reconciliation;

import java.util.Collection;
import java.util.Map;

public interface LedgerReader {

    /** The total of each entry that exists; references without an entry are absent. @throws LedgerReadException if the ledger cannot be read */
    Map<String, Long> totals(Collection<String> references);
}