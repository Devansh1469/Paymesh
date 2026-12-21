package com.paymesh.payment;

import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** A provider whose behaviour the test scripts, and which counts how often it was called. */
public final class ScriptedProvider implements PaymentProvider {

    private final String name;
    private final Supplier<ChargeOutcome> behaviour;
    private final AtomicInteger calls = new AtomicInteger();

    public ScriptedProvider(String name, Supplier<ChargeOutcome> behaviour) {
        this.name = name;
        this.behaviour = behaviour;
    }

    public static ScriptedProvider returning(String name, ChargeOutcome outcome) {
        return new ScriptedProvider(name, () -> outcome);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public ChargeOutcome charge(ChargeRequest request) {
        calls.incrementAndGet();
        return behaviour.get();
    }

    public int calls() {
        return calls.get();
    }
}