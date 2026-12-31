package com.paymesh.payment;

import com.paymesh.payment.domain.webhook.SendOutcome;
import com.paymesh.payment.domain.webhook.WebhookRequest;
import com.paymesh.payment.domain.webhook.WebhookSender;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** Records every attempt, answers Delivered unless scripted otherwise, and can slow calls to observe concurrency. */
public final class ScriptedWebhookSender implements WebhookSender {

    private static final Function<WebhookRequest, SendOutcome> DELIVER = request -> new SendOutcome.Delivered(200);

    private final List<WebhookRequest> requests = new CopyOnWriteArrayList<>();
    private final Map<String, AtomicInteger> inFlight = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> peak = new ConcurrentHashMap<>();
    private volatile Function<WebhookRequest, SendOutcome> behaviour = DELIVER;
    private volatile long delayMillis;

    public void behave(Function<WebhookRequest, SendOutcome> behaviour) {
        this.behaviour = behaviour;
    }

    public void delayEachCallBy(long millis) {
        this.delayMillis = millis;
    }

    public void reset() {
        requests.clear();
        inFlight.clear();
        peak.clear();
        behaviour = DELIVER;
        delayMillis = 0;
    }

    @Override
    public SendOutcome send(WebhookRequest request) {
        requests.add(request);
        AtomicInteger current = inFlight.computeIfAbsent(request.url(), url -> new AtomicInteger());
        int concurrent = current.incrementAndGet();
        peak.computeIfAbsent(request.url(), url -> new AtomicInteger()).accumulateAndGet(concurrent, Math::max);
        try {
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
            return behaviour.apply(request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new SendOutcome.Failed(null, "interrupted");
        } finally {
            current.decrementAndGet();
        }
    }

    public List<WebhookRequest> requestsTo(String url) {
        return requests.stream().filter(request -> request.url().equals(url)).toList();
    }

    public int peakConcurrency(String url) {
        AtomicInteger value = peak.get(url);
        return value == null ? 0 : value.get();
    }
}