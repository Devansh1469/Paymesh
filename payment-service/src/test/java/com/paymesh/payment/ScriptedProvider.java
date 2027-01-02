package com.paymesh.payment;

import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.List; 
import java.util.concurrent.CopyOnWriteArrayList;

/** A provider whose behaviour the test scripts, and which counts how often it was called. */
public final class ScriptedProvider implements PaymentProvider {

    private final String name;
    private final Supplier<ChargeOutcome> behaviour;
    private volatile Supplier<RefundOutcome> refundBehaviour = () -> new RefundOutcome.Rejected("refunds not scripted");
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger refundCalls = new AtomicInteger();
    private final List<ChargeRequest> chargeRequests = new CopyOnWriteArrayList<>();
    private final List<RefundRequest> refundRequests = new CopyOnWriteArrayList<>();

    public List<ChargeRequest> chargeRequests() {
        return chargeRequests;
    }

    public List<RefundRequest> refundRequests() {
        return refundRequests;
    }

    public ScriptedProvider(String name, Supplier<ChargeOutcome> behaviour) {
        this.name = name;
        this.behaviour = behaviour;
    }

    public static ScriptedProvider returning(String name, ChargeOutcome outcome) {
        return new ScriptedProvider(name, () -> outcome);
    }

    /** Scripts what every refund answers. Can be called again mid-test to change it. Returns the provider, so it chains. */
    public ScriptedProvider refundingWith(RefundOutcome outcome) {
        return refundingBy(() -> outcome);
    }

    public ScriptedProvider refundingBy(Supplier<RefundOutcome> behaviour) {
        this.refundBehaviour = behaviour;
        return this;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public ChargeOutcome charge(ChargeRequest request) {
        chargeRequests.add(request);
        calls.incrementAndGet();
        return behaviour.get();
    }

    @Override
    public RefundOutcome refund(RefundRequest request) {
        refundRequests.add(request);
        refundCalls.incrementAndGet();
        return refundBehaviour.get();
    }

    public int calls() {
        return calls.get();
    }

    public int refundCalls() {
        return refundCalls.get();
    }
}