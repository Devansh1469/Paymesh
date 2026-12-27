package com.paymesh.payment;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records every delivery, and answers Delivered unless an outage or a per-payment script says otherwise. */
public final class ScriptedLedgerGateway implements LedgerGateway {

    private final List<PaymentCaptured> received = new CopyOnWriteArrayList<>();
    private final Map<UUID, Deque<LedgerOutcome>> scripts = new ConcurrentHashMap<>();
    private volatile boolean outage;

    public void script(UUID paymentId, LedgerOutcome... outcomes) {
        scripts.put(paymentId, new ConcurrentLinkedDeque<>(List.of(outcomes)));
    }

    /** While true, every delivery fails as if the transport were down. */
    public void setOutage(boolean outage) {
        this.outage = outage;
    }

    @Override
    public LedgerOutcome recordCapture(PaymentCaptured event) {
        received.add(event);
        if (outage) {
            return new LedgerOutcome.Unavailable("scripted outage");
        }
        Deque<LedgerOutcome> script = scripts.get(event.paymentId());
        LedgerOutcome next = script == null ? null : script.pollFirst();
        return next != null ? next : new LedgerOutcome.Delivered();
    }

    public int totalReceived() {
        return received.size();
    }

    /** Tests share one database, so each test looks only at its own payment. */
    public List<PaymentCaptured> receivedFor(UUID paymentId) {
        return received.stream().filter(e -> e.paymentId().equals(paymentId)).toList();
    }
}