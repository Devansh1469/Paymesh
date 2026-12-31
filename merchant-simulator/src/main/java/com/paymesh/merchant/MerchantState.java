package com.paymesh.merchant;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Component;

/** Everything the simulated merchant remembers. A test tool, so it is all in memory. */
@Component
class MerchantState {

    enum Mode {
        /** Accepts valid, fresh events. */
        UP,
        /** Answers 503 to everything, like a merchant that is down. */
        DOWN,
        /** Answers 500 to a share of requests. */
        FLAKY
    }

    record Received(int order, String merchant, String eventId, String type, int attempt, Instant receivedAt) {}

    record Snapshot(Mode mode, int failPercent, int secrets, int accepted, long duplicates, Map<String, Long> rejected) {}

    private Mode mode = Mode.UP;
    private int failPercent;
    private List<String> secrets = List.of();
    private final List<Received> accepted = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private long duplicates;
    private final Map<String, Long> rejected = new TreeMap<>();

    synchronized void configure(Mode newMode, Integer newFailPercent, List<String> newSecrets) {
        if (newMode != null) {
            mode = newMode;
        }
        if (newFailPercent != null) {
            failPercent = newFailPercent;
        }
        if (newSecrets != null) {
            secrets = List.copyOf(newSecrets);
        }
    }

    synchronized List<String> secrets() {
        return secrets;
    }

    /** The status to answer with instead of processing the request, if the merchant is currently failing. */
    synchronized OptionalInt failureStatus(RandomGenerator random) {
        return switch (mode) {
            case DOWN -> OptionalInt.of(503);
            case FLAKY -> random.nextInt(100) < failPercent ? OptionalInt.of(500) : OptionalInt.empty();
            case UP -> OptionalInt.empty();
        };
    }

    synchronized void reject(String reason) {
        rejected.merge(reason, 1L, Long::sum);
    }

    /** @return false if this event had already been accepted, which a merchant must treat as harmless */
    synchronized boolean accept(String merchant, String eventId, String type, int attempt, Instant now) {
        if (!seen.add(merchant + "/" + eventId)) {
            duplicates++;
            return false;
        }
        accepted.add(new Received(accepted.size() + 1, merchant, eventId, type, attempt, now));
        return true;
    }

    synchronized List<Received> accepted(String merchant) {
        return accepted.stream().filter(r -> merchant == null || r.merchant().equals(merchant)).toList();
    }

    synchronized Snapshot snapshot() {
        return new Snapshot(mode, failPercent, secrets.size(), accepted.size(), duplicates, Map.copyOf(rejected));
    }

    synchronized void clearReceived() {
        accepted.clear();
        seen.clear();
        duplicates = 0;
        rejected.clear();
    }
}