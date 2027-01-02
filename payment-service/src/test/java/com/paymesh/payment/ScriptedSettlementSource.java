package com.paymesh.payment;

import com.paymesh.payment.domain.reconciliation.SettlementSource;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/** Answers a fetch from a script, and remembers what was asked. */
public final class ScriptedSettlementSource implements SettlementSource {

    public record Asked(String provider, Instant from, Instant to) {}

    private final List<Asked> asked = new CopyOnWriteArrayList<>();
    private volatile Supplier<String> answer = () -> {
        throw new com.paymesh.payment.domain.reconciliation.SettlementSourceException("no settlement file scripted");
    };

    public void answerWith(String content) {
        this.answer = () -> content;
    }

    public void failWith(RuntimeException failure) {
        this.answer = () -> {
            throw failure;
        };
    }

    @Override
    public String fetch(String provider, Instant from, Instant to) {
        asked.add(new Asked(provider, from, to));
        return answer.get();
    }

    public List<Asked> asked() {
        return asked;
    }
}