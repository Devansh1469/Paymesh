package com.paymesh.payment;

import com.paymesh.payment.domain.ledger.CaptureEntry;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records every delivery, and answers Recorded unless a payment has a scripted sequence. */
public final class ScriptedLedgerGateway implements LedgerGateway {

    private final List<CaptureEntry> received = new CopyOnWriteArrayList<>();
    private final Map<UUID, Deque<LedgerOutcome>> scripts = new ConcurrentHashMap<>();

    public void script(UUID paymentId, LedgerOutcome... outcomes) {
        scripts.put(paymentId, new ConcurrentLinkedDeque<>(List.of(outcomes)));
    }

    @Override
    public LedgerOutcome recordCapture(CaptureEntry entry) {
        received.add(entry);
        Deque<LedgerOutcome> script = scripts.get(entry.paymentId());
        LedgerOutcome next = script == null ? null : script.pollFirst();
        return next != null ? next : new LedgerOutcome.Recorded();
    }

    /** Tests share one database, so each test looks only at its own payment. */
    public List<CaptureEntry> receivedFor(UUID paymentId) {
        return received.stream().filter(e -> e.paymentId().equals(paymentId)).toList();
    }
}