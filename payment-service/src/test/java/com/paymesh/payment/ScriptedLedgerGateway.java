package com.paymesh.payment;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records every delivery, and answers Delivered unless an outage or a script says otherwise. */
public final class ScriptedLedgerGateway implements LedgerGateway {

    private final List<PaymentCaptured> captures = new CopyOnWriteArrayList<>();
    private final List<PaymentRefunded> refunds = new CopyOnWriteArrayList<>();
    private final Map<UUID, Deque<LedgerOutcome>> captureScripts = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<LedgerOutcome>> refundScripts = new ConcurrentHashMap<>();
    private volatile boolean outage;

    /** Scripts the answers to one payment's capture. */
    public void script(UUID paymentId, LedgerOutcome... outcomes) {
        captureScripts.put(paymentId, new ConcurrentLinkedDeque<>(List.of(outcomes)));
    }

    /** Scripts the answers to one refund. */
    public void scriptRefund(UUID refundId, LedgerOutcome... outcomes) {
        refundScripts.put(refundId, new ConcurrentLinkedDeque<>(List.of(outcomes)));
    }

    /** While true, every delivery fails as if the transport were down. */
    public void setOutage(boolean outage) {
        this.outage = outage;
    }

    @Override
    public LedgerOutcome recordCapture(PaymentCaptured event) {
        captures.add(event);
        return answer(captureScripts.get(event.paymentId()));
    }

    @Override
    public LedgerOutcome recordRefund(PaymentRefunded event) {
        refunds.add(event);
        return answer(refundScripts.get(event.refundId()));
    }

    private LedgerOutcome answer(Deque<LedgerOutcome> script) {
        if (outage) {
            return new LedgerOutcome.Unavailable("scripted outage");
        }
        LedgerOutcome next = script == null ? null : script.pollFirst();
        return next != null ? next : new LedgerOutcome.Delivered();
    }

    /** Every delivery attempt, captures and refunds. */
    public int totalReceived() {
        return captures.size() + refunds.size();
    }

    /** Tests share one database, so each test looks only at its own payment. */
    public List<PaymentCaptured> receivedFor(UUID paymentId) {
        return captures.stream().filter(e -> e.paymentId().equals(paymentId)).toList();
    }

    public List<PaymentRefunded> refundsReceivedFor(UUID paymentId) {
        return refunds.stream().filter(e -> e.paymentId().equals(paymentId)).toList();
    }
}