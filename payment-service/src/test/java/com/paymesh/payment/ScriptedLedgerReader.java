package com.paymesh.payment;

import com.paymesh.payment.domain.reconciliation.LedgerReadException;
import com.paymesh.payment.domain.reconciliation.LedgerReader;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Answers ledger reads from a table the test fills in, like the real ledger: only existing entries are returned. */
public final class ScriptedLedgerReader implements LedgerReader {

    private final Map<String, Long> entries = new ConcurrentHashMap<>();
    private volatile boolean down;

    public void has(String ledgerReference, long totalPaise) {
        entries.put(ledgerReference, totalPaise);
    }

    public void setDown(boolean down) {
        this.down = down;
    }

    public void reset() {
        entries.clear();
        down = false;
    }

    @Override
    public Map<String, Long> totals(Collection<String> references) {
        if (down) {
            throw new LedgerReadException("the ledger could not be read");
        }
        Map<String, Long> answer = new HashMap<>();
        references.stream().filter(entries::containsKey).forEach(reference -> answer.put(reference, entries.get(reference)));
        return answer;
    }
}